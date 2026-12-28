package io.github.fate_grand_automata.scripts.alerts

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.entrypoints.AutoCEBomb
import io.github.fate_grand_automata.scripts.entrypoints.AutoFriendGacha
import io.github.fate_grand_automata.scripts.entrypoints.AutoGiftBox
import io.github.fate_grand_automata.scripts.entrypoints.AutoLottery
import io.github.fate_grand_automata.scripts.entrypoints.AutoServantLevel
import io.github.fate_grand_automata.scripts.entrypoints.AutoSkillLevel
import io.github.fate_grand_automata.scripts.entrypoints.SupportImageMaker
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum
import io.github.lib_automata.ScriptAbortException
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class StopAlertsTest {

    private class FakeHttpClient(
        private val responder: (method: String, url: String, body: String?, headers: Map<String, String>) -> AlertHttpResponse
    ) : AlertHttpClient {
        data class Call(val method: String, val url: String, val body: String?, val headers: Map<String, String>)
        val calls = mutableListOf<Call>()
        val redirectFlags = mutableListOf<Boolean>()

        override fun get(url: String, headers: Map<String, String>, followRedirects: Boolean): AlertHttpResponse {
            calls += Call("GET", url, null, headers)
            redirectFlags += followRedirects
            return responder("GET", url, null, headers)
        }

        override fun postJson(
            url: String,
            jsonBody: String,
            headers: Map<String, String>,
            followRedirects: Boolean
        ): AlertHttpResponse {
            calls += Call("POST_JSON", url, jsonBody, headers)
            redirectFlags += followRedirects
            return responder("POST_JSON", url, jsonBody, headers)
        }

        override fun postForm(url: String, formFields: Map<String, String>, headers: Map<String, String>): AlertHttpResponse {
            val encoded = formFields.entries.joinToString("&") { "${it.key}=${it.value}" }
            calls += Call("POST_FORM", url, encoded, headers)
            return responder("POST_FORM", url, encoded, headers)
        }
    }

    @Test
    fun `shouldNotify respects master toggle, configuration, mode opt-outs, and category opt-outs`() {
        val baseWebhook = StopAlertConfig(
            enabled = true,
            method = StopAlertMethod.Webhook,
            webhookUrl = "https://example.com/hook"
        )

        // Defaults: normal & error enabled, manual disabled
        assertThat(baseWebhook.shouldNotify(ScriptModeEnum.Battle, StopAlertCategory.Normal)).isTrue()
        assertThat(baseWebhook.shouldNotify(ScriptModeEnum.Lottery, StopAlertCategory.Error)).isTrue()
        assertThat(baseWebhook.shouldNotify(ScriptModeEnum.Battle, StopAlertCategory.Manual)).isFalse()

        // Master toggle off
        assertThat(baseWebhook.copy(enabled = false).shouldNotify(ScriptModeEnum.Battle, StopAlertCategory.Error)).isFalse()

        // Missing webhook URL
        assertThat(baseWebhook.copy(webhookUrl = "").shouldNotify(ScriptModeEnum.Battle, StopAlertCategory.Error)).isFalse()
        assertThat(baseWebhook.copy(webhookUrl = "ftp://example.com").shouldNotify(ScriptModeEnum.Battle, StopAlertCategory.Error)).isFalse()

        // Per-mode opt-out
        val optedOut = baseWebhook.copy(optedOutModes = setOf(ScriptModeEnum.FP, ScriptModeEnum.PresentBox))
        assertThat(optedOut.shouldNotify(ScriptModeEnum.FP, StopAlertCategory.Normal)).isFalse()
        assertThat(optedOut.shouldNotify(ScriptModeEnum.PresentBox, StopAlertCategory.Error)).isFalse()
        assertThat(optedOut.shouldNotify(ScriptModeEnum.Lottery, StopAlertCategory.Normal)).isTrue()

        // Per-category opt-outs
        val manualOnNormalOff = baseWebhook.copy(notifyOnNormalStop = false, notifyOnManualStop = true)
        assertThat(manualOnNormalOff.shouldNotify(ScriptModeEnum.Battle, StopAlertCategory.Normal)).isFalse()
        assertThat(manualOnNormalOff.shouldNotify(ScriptModeEnum.Battle, StopAlertCategory.Manual)).isTrue()
        assertThat(manualOnNormalOff.shouldNotify(ScriptModeEnum.Battle, StopAlertCategory.Error)).isTrue()

        // Google Apps Script method configuration checks (https only)
        val appsScriptBase = StopAlertConfig(
            enabled = true,
            method = StopAlertMethod.GoogleAppsScript,
            appsScriptUrl = "https://script.google.com/macros/s/abc/exec"
        )
        assertThat(appsScriptBase.isConfigured()).isTrue()
        assertThat(appsScriptBase.shouldNotify(ScriptModeEnum.Battle, StopAlertCategory.Normal)).isTrue()
        assertThat(appsScriptBase.copy(appsScriptUrl = "https://example.com/relay").isConfigured()).isTrue()
        assertThat(appsScriptBase.copy(appsScriptUrl = "").isConfigured()).isFalse()
        assertThat(appsScriptBase.copy(appsScriptUrl = "http://script.google.com/macros/s/abc/exec").isConfigured()).isFalse()
        assertThat(appsScriptBase.copy(optedOutModes = setOf(ScriptModeEnum.Battle)).shouldNotify(ScriptModeEnum.Battle, StopAlertCategory.Normal)).isFalse()
    }

    @Test
    fun `classifier categorizes all 8 script modes and exit types accurately`() {
        val battleState = mockk<AutoBattle.ExitState>(relaxed = true)

        assertThat(
            ScriptExitClassifier.classify(ScriptAbortException(), ScriptModeEnum.Lottery, "").category
        ).isEqualTo(StopAlertCategory.Manual)

        assertThat(
            ScriptExitClassifier.classify(AutoBattle.ExitException(AutoBattle.ExitReason.Abort, battleState), ScriptModeEnum.FP, "Stopped")
                .let { it.mode to it.category }
        ).isEqualTo(ScriptModeEnum.Battle to StopAlertCategory.Manual)

        assertThat(
            ScriptExitClassifier.classify(AutoBattle.ExitException(AutoBattle.ExitReason.APRanOut, battleState), ScriptModeEnum.Battle, "AP ran out")
                .category
        ).isEqualTo(StopAlertCategory.Normal)

        assertThat(
            ScriptExitClassifier.classify(AutoBattle.ExitException(AutoBattle.ExitReason.Unexpected(RuntimeException("boom")), battleState), ScriptModeEnum.Battle, "Unexpected")
                .category
        ).isEqualTo(StopAlertCategory.Error)

        assertThat(
            ScriptExitClassifier.classify(AutoLottery.ExitException(AutoLottery.ExitReason.PresentBoxFull), ScriptModeEnum.Battle, "Present box full")
                .let { it.mode to it.category }
        ).isEqualTo(ScriptModeEnum.Lottery to StopAlertCategory.Normal)

        assertThat(
            ScriptExitClassifier.classify(AutoLottery.ExitException(AutoLottery.ExitReason.NavigationFailed), ScriptModeEnum.Lottery, "Nav failed")
                .category
        ).isEqualTo(StopAlertCategory.Error)

        assertThat(
            ScriptExitClassifier.classify(AutoGiftBox.ExitException(AutoGiftBox.ExitReason.NoEmbersFound), ScriptModeEnum.Battle, "No embers")
                .let { it.mode to it.category }
        ).isEqualTo(ScriptModeEnum.PresentBox to StopAlertCategory.Normal)

        assertThat(
            ScriptExitClassifier.classify(AutoGiftBox.ExitException(AutoGiftBox.ExitReason.FilterFailed), ScriptModeEnum.PresentBox, "Filter failed")
                .category
        ).isEqualTo(StopAlertCategory.Error)

        assertThat(
            ScriptExitClassifier.classify(AutoFriendGacha.ExitException(AutoFriendGacha.ExitReason.InventoryFull), ScriptModeEnum.Battle, "Full")
                .let { it.mode to it.category }
        ).isEqualTo(ScriptModeEnum.FP to StopAlertCategory.Normal)

        assertThat(
            ScriptExitClassifier.classify(AutoCEBomb.ExitException(AutoCEBomb.ExitReason.NoSuitableTargetCEFound), ScriptModeEnum.Battle, "No CE")
                .let { it.mode to it.category }
        ).isEqualTo(ScriptModeEnum.CEBomb to StopAlertCategory.Normal)

        assertThat(
            ScriptExitClassifier.classify(SupportImageMaker.ExitException(SupportImageMaker.ExitReason.Success), ScriptModeEnum.Battle, "Done")
                .let { it.mode to it.category }
        ).isEqualTo(ScriptModeEnum.SupportImageMaker to StopAlertCategory.Normal)

        assertThat(
            ScriptExitClassifier.classify(AutoServantLevel.ExitException(AutoServantLevel.ExitReason.Abort), ScriptModeEnum.Battle, "Aborted")
                .let { it.mode to it.category }
        ).isEqualTo(ScriptModeEnum.ServantLevel to StopAlertCategory.Manual)

        assertThat(
            ScriptExitClassifier.classify(AutoServantLevel.ExitException(AutoServantLevel.ExitReason.MaxLevelAchieved), ScriptModeEnum.ServantLevel, "Max")
                .category
        ).isEqualTo(StopAlertCategory.Normal)

        assertThat(
            ScriptExitClassifier.classify(AutoSkillLevel.ExitException(AutoSkillLevel.ExitReason.DetectionFailed, emptyList()), ScriptModeEnum.Battle, "Detect fail")
                .let { it.mode to it.category }
        ).isEqualTo(ScriptModeEnum.SkillLevel to StopAlertCategory.Error)

        assertThat(
            ScriptExitClassifier.classify(IllegalStateException("crash"), ScriptModeEnum.Battle, "", isKnownError = false)
                .let { it.mode to it.category }
        ).isEqualTo(ScriptModeEnum.Battle to StopAlertCategory.Error)
    }

    @Test
    fun `webhook sender formats valid JSON and sets optional Bearer header`() {
        val fake = FakeHttpClient { _, _, _, _ -> AlertHttpResponse(200, "{\"ok\":true}") }
        val event = ScriptStopEvent(
            mode = ScriptModeEnum.Lottery,
            category = StopAlertCategory.Normal,
            reasonSummary = "Present box \"full\"\nnow",
            details = "Line 1\nLine 2",
            timestampIso = "2026-12-29T02:20:00+07:00"
        )
        val config = StopAlertConfig(
            enabled = true,
            method = StopAlertMethod.Webhook,
            webhookUrl = "https://hooks.example.com/fga",
            webhookSecret = "my-secret-token"
        )

        WebhookAlertSender.send(config, event, appInfo = "FGA-L 0.1.15 (ci)", isTest = false, httpClient = fake)

        assertThat(fake.calls.size).isEqualTo(1)
        val call = fake.calls.first()
        assertThat(call.url).isEqualTo("https://hooks.example.com/fga")
        assertThat(call.headers["Authorization"]).isEqualTo("Bearer my-secret-token")
        assertThat(call.body!!).contains("\"mode\":\"Lottery\"")
        assertThat(call.body).contains("\"category\":\"Normal\"")
        assertThat(call.body).contains("\"app\":\"FGA-L 0.1.15 (ci)\"")
        assertThat(call.body).contains("\"test\":false")
        assertThat(call.body).contains("Present box \\\"full\\\"\\nnow")

        // Without secret: no Authorization header
        val fakeNoAuth = FakeHttpClient { _, _, _, _ -> AlertHttpResponse(204, "") }
        WebhookAlertSender.send(config.copy(webhookSecret = ""), event, appInfo = "FGA-L", isTest = true, httpClient = fakeNoAuth)
        assertThat(fakeNoAuth.calls.first().headers["Authorization"]).isNull()
        assertThat(fakeNoAuth.calls.first().body!!).contains("\"test\":true")
    }

    @Test
    fun `webhook sender throws StopAlertException on non-2xx response`() {
        val fake = FakeHttpClient { _, _, _, _ -> AlertHttpResponse(401, "Unauthorized") }
        val config = StopAlertConfig(enabled = true, method = StopAlertMethod.Webhook, webhookUrl = "https://hooks.example.com/fga")
        val ex = assertThrows<StopAlertException> {
            WebhookAlertSender.send(config, StopAlertFormatter.formatTestEvent(), appInfo = "FGA-L", httpClient = fake)
        }
        assertThat(ex.message!!).contains("401")
    }

    private val execUrl = "https://script.google.com/macros/s/AKfycb_test/exec"
    private val echoUrl = "https://script.googleusercontent.com/macros/echo?user_content_key=xyz"

    private fun appsScriptEvent() = ScriptStopEvent(
        mode = ScriptModeEnum.Lottery,
        category = StopAlertCategory.Normal,
        reasonSummary = "Present box full",
        details = "Line 1\nLine 2",
        timestampIso = "2026-12-29T02:20:00+07:00"
    )

    @Test
    fun `apps script payload includes optional to and token only when set`() {
        val event = appsScriptEvent()
        val bare = StopAlertConfig(
            enabled = true,
            method = StopAlertMethod.GoogleAppsScript,
            appsScriptUrl = execUrl
        )

        val withoutOptional = GoogleAppsScriptAlertSender.buildPayloadJson(
            config = bare,
            event = event,
            subject = "Subject",
            body = "Body",
            appInfo = "FGA-L 0.1.15 (ci)",
            isTest = false
        )
        assertThat(withoutOptional).contains("\"subject\":\"Subject\"")
        assertThat(withoutOptional).contains("\"body\":\"Body\"")
        assertThat(withoutOptional).contains("\"mode\":\"Lottery\"")
        assertThat(withoutOptional).contains("\"category\":\"Normal\"")
        assertThat(withoutOptional).contains("\"reason\":\"Present box full\"")
        assertThat(withoutOptional).contains("\"timestamp\":\"2026-12-29T02:20:00+07:00\"")
        assertThat(withoutOptional).contains("\"app\":\"FGA-L 0.1.15 (ci)\"")
        assertThat(withoutOptional).contains("\"test\":false")
        assertThat(withoutOptional).doesNotContain("\"to\"")
        assertThat(withoutOptional).doesNotContain("\"token\"")

        val withOptional = GoogleAppsScriptAlertSender.buildPayloadJson(
            config = bare.copy(
                appsScriptRecipientEmail = "alerts@example.com",
                appsScriptToken = "shared-\"secret"
            ),
            event = event,
            subject = "Subject",
            body = "Body",
            appInfo = "FGA-L",
            isTest = true
        )
        assertThat(withOptional).contains("\"to\":\"alerts@example.com\"")
        assertThat(withOptional).contains("\"token\":\"shared-\\\"secret\"")
        assertThat(withOptional).contains("\"test\":true")
    }

    @Test
    fun `apps script follows 302 echo redirect with GET and succeeds on ok true`() {
        val fake = FakeHttpClient { method, url, _, _ ->
            when {
                method == "POST_JSON" && url == execUrl ->
                    AlertHttpResponse(302, "", mapOf("location" to echoUrl))
                method == "GET" && url == echoUrl ->
                    AlertHttpResponse(200, """{"ok":true}""")
                else -> AlertHttpResponse(500, "unexpected $method $url")
            }
        }
        val config = StopAlertConfig(
            enabled = true,
            method = StopAlertMethod.GoogleAppsScript,
            appsScriptUrl = execUrl,
            appsScriptRecipientEmail = "alerts@example.com",
            appsScriptToken = "shared-secret"
        )

        GoogleAppsScriptAlertSender.send(config, appsScriptEvent(), appInfo = "FGA-L", httpClient = fake)

        assertThat(fake.calls.size).isEqualTo(2)
        assertThat(fake.calls[0].method).isEqualTo("POST_JSON")
        assertThat(fake.calls[0].url).isEqualTo(execUrl)
        assertThat(fake.calls[0].body!!).contains("\"to\":\"alerts@example.com\"")
        assertThat(fake.calls[0].body!!).contains("\"token\":\"shared-secret\"")
        assertThat(fake.calls[0].headers.containsKey("Authorization")).isFalse()
        assertThat(fake.redirectFlags[0]).isFalse()
        assertThat(fake.calls[1].method).isEqualTo("GET")
        assertThat(fake.calls[1].url).isEqualTo(echoUrl)
        assertThat(fake.redirectFlags[1]).isFalse()
    }

    @Test
    fun `apps script accepts a direct 2xx response and follows 303 redirects`() {
        val direct = FakeHttpClient { _, _, _, _ -> AlertHttpResponse(200, """{"ok":true}""") }
        val config = StopAlertConfig(
            enabled = true,
            method = StopAlertMethod.GoogleAppsScript,
            appsScriptUrl = execUrl
        )
        GoogleAppsScriptAlertSender.send(config, appsScriptEvent(), appInfo = "FGA-L", isTest = true, httpClient = direct)
        assertThat(direct.calls.size).isEqualTo(1)
        assertThat(direct.calls[0].body!!).contains("\"test\":true")
        assertThat(direct.calls[0].body!!).doesNotContain("\"to\"")
        assertThat(direct.calls[0].body!!).doesNotContain("\"token\"")

        val seeOther = FakeHttpClient { method, url, _, _ ->
            when {
                method == "POST_JSON" && url == execUrl ->
                    AlertHttpResponse(303, "", mapOf("Location" to echoUrl))
                method == "GET" && url == echoUrl ->
                    AlertHttpResponse(200, """{"ok":true}""")
                else -> AlertHttpResponse(500, "unexpected")
            }
        }
        GoogleAppsScriptAlertSender.send(config, appsScriptEvent(), appInfo = "FGA-L", httpClient = seeOther)
        assertThat(seeOther.calls.map { it.method }).isEqualTo(listOf("POST_JSON", "GET"))
    }

    @Test
    fun `apps script redirect to Google sign-in asks to redeploy with Anyone access`() {
        val fake = FakeHttpClient { method, _, _, _ ->
            if (method == "POST_JSON") {
                AlertHttpResponse(
                    302,
                    "",
                    mapOf("location" to "https://accounts.google.com/ServiceLogin?continue=https://script.google.com/")
                )
            } else {
                AlertHttpResponse(200, "<html>Sign in</html>")
            }
        }
        val config = StopAlertConfig(
            enabled = true,
            method = StopAlertMethod.GoogleAppsScript,
            appsScriptUrl = execUrl
        )

        val ex = assertThrows<StopAlertException> {
            GoogleAppsScriptAlertSender.send(config, appsScriptEvent(), appInfo = "FGA-L", httpClient = fake)
        }
        assertThat(ex.message!!).contains("Who has access: Anyone")
        assertThat(fake.calls.size).isEqualTo(1)
    }

    @Test
    fun `apps script ok false surfaces the script error message`() {
        val fake = FakeHttpClient { method, url, _, _ ->
            when {
                method == "POST_JSON" && url == execUrl ->
                    AlertHttpResponse(302, "", mapOf("location" to echoUrl))
                else -> AlertHttpResponse(200, """{"ok":false,"error":"Invalid token"}""")
            }
        }
        val config = StopAlertConfig(
            enabled = true,
            method = StopAlertMethod.GoogleAppsScript,
            appsScriptUrl = execUrl,
            appsScriptToken = "wrong"
        )

        val ex = assertThrows<StopAlertException> {
            GoogleAppsScriptAlertSender.send(config, appsScriptEvent(), appInfo = "FGA-L", httpClient = fake)
        }
        assertThat(ex.message!!).contains("Invalid token")
    }

    @Test
    fun `apps script rejects non-https URLs and non-2xx final responses`() {
        val fake = FakeHttpClient { _, _, _, _ -> AlertHttpResponse(200, """{"ok":true}""") }
        val httpConfig = StopAlertConfig(
            enabled = true,
            method = StopAlertMethod.GoogleAppsScript,
            appsScriptUrl = "http://script.google.com/macros/s/abc/exec"
        )
        val badUrl = assertThrows<StopAlertException> {
            GoogleAppsScriptAlertSender.send(httpConfig, appsScriptEvent(), appInfo = "FGA-L", httpClient = fake)
        }
        assertThat(badUrl.message!!).contains("https://")
        assertThat(fake.calls.size).isEqualTo(0)

        val failing = FakeHttpClient { method, _, _, _ ->
            if (method == "POST_JSON") AlertHttpResponse(302, "", mapOf("location" to echoUrl))
            else AlertHttpResponse(500, "Server error")
        }
        val ex = assertThrows<StopAlertException> {
            GoogleAppsScriptAlertSender.send(
                httpConfig.copy(appsScriptUrl = execUrl),
                appsScriptEvent(),
                appInfo = "FGA-L",
                httpClient = failing
            )
        }
        assertThat(ex.message!!).contains("500")
    }

    @Test
    fun `apps script template matches the documented Code gs and emails the script owner by default`() {
        val code = GoogleAppsScriptTemplate.CODE_GS
        assertThat(code).contains("JSON.parse(e.postData.contents)")
        assertThat(code).contains("const EXPECTED_TOKEN = \"\";")
        assertThat(code).contains("data.token !== EXPECTED_TOKEN")
        assertThat(code).contains("Session.getActiveUser().getEmail()")
        assertThat(code).contains("MailApp.sendEmail({ to: to, subject: subject, body: body })")
        assertThat(code).contains("ContentService.MimeType.JSON")
        assertThat(GoogleAppsScriptTemplate.EDITOR_URL).isEqualTo("https://script.google.com/home/start")
    }
}
