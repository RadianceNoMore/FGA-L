package io.github.fate_grand_automata.scripts.alerts

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.doesNotContain
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotEmpty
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
import java.nio.charset.StandardCharsets
import java.util.Base64

class StopAlertsTest {

    private class FakeHttpClient(
        private val responder: (method: String, url: String, body: String?, headers: Map<String, String>) -> AlertHttpResponse
    ) : AlertHttpClient {
        data class Call(val method: String, val url: String, val body: String?, val headers: Map<String, String>)
        val calls = mutableListOf<Call>()

        override fun get(url: String, headers: Map<String, String>): AlertHttpResponse {
            calls += Call("GET", url, null, headers)
            return responder("GET", url, null, headers)
        }

        override fun postJson(url: String, jsonBody: String, headers: Map<String, String>): AlertHttpResponse {
            calls += Call("POST_JSON", url, jsonBody, headers)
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

        // GoogleAccount method configuration checks
        val googleBase = StopAlertConfig(
            enabled = true,
            method = StopAlertMethod.GoogleAccount,
            googleClientId = "12345.apps.googleusercontent.com",
            googleRefreshToken = "refresh-tok",
            googleConnectedEmail = "user@gmail.com"
        )
        assertThat(googleBase.isConfigured()).isTrue()
        assertThat(googleBase.effectiveGoogleRecipient()).isEqualTo("user@gmail.com")
        assertThat(googleBase.copy(googleRecipientEmail = "alt@gmail.com").effectiveGoogleRecipient()).isEqualTo("alt@gmail.com")
        assertThat(googleBase.copy(googleRefreshToken = "", googleAccessToken = "").isConfigured()).isFalse()
        assertThat(googleBase.copy(googleClientId = "").isConfigured()).isFalse()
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

    @Test
    fun `gmail oauth PKCE challenge and authorization URL match RFC 7636`() {
        // RFC 7636 Appendix B test vector
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        val challenge = GmailOAuthClient.computeCodeChallenge(verifier)
        assertThat(challenge).isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")

        val generated = GmailOAuthClient.generateCodeVerifier()
        assertThat(generated).isNotEmpty()
        assertThat(generated).doesNotContain("=")
        assertThat(generated).doesNotContain("+")
        assertThat(generated).doesNotContain("/")

        val authUrl = GmailOAuthClient.buildAuthorizationUrl(
            clientId = "test-client-id.apps.googleusercontent.com",
            redirectUri = "http://127.0.0.1:41234/callback",
            codeChallenge = challenge,
            state = "abc123"
        )
        assertThat(authUrl).contains("accounts.google.com/o/oauth2/v2/auth")
        assertThat(authUrl).contains("code_challenge_method=S256")
        assertThat(authUrl).contains("access_type=offline")
        assertThat(authUrl).contains("prompt=consent")
        assertThat(authUrl).contains("gmail.send")
        assertThat(authUrl).contains("userinfo.email")
        assertThat(authUrl).contains("state=abc123")
    }

    @Test
    fun `gmail oauth refreshes expired token and sends base64url RFC 2822 message`() {
        val fake = FakeHttpClient { _, url, _, headers ->
            when {
                url == GmailOAuthClient.TOKEN_ENDPOINT -> AlertHttpResponse(
                    200,
                    """{"access_token":"fresh-access-tok","expires_in":3600,"token_type":"Bearer"}"""
                )
                url == GmailOAuthClient.GMAIL_SEND_ENDPOINT -> {
                    assertThat(headers["Authorization"]).isEqualTo("Bearer fresh-access-tok")
                    AlertHttpResponse(200, """{"id":"msg-123"}""")
                }
                else -> AlertHttpResponse(404, "not found")
            }
        }

        val config = StopAlertConfig(
            enabled = true,
            method = StopAlertMethod.GoogleAccount,
            googleClientId = "cid",
            googleClientSecret = "csec",
            googleAccessToken = "stale-tok",
            googleRefreshToken = "refresh-tok",
            googleTokenExpiryEpochSec = 1000L,
            googleConnectedEmail = "me@gmail.com"
        )

        var persistedToken: String? = null
        var persistedExpiry: Long? = null

        GmailOAuthClient.sendMessage(
            config = config,
            subject = "[FGA] Battle stopped (Normal): AP ran out",
            body = "Line 1\nLine 2",
            httpClient = fake,
            nowEpochSec = 2000L,
            onTokenRefreshed = { tok, exp ->
                persistedToken = tok
                persistedExpiry = exp
            }
        )

        assertThat(persistedToken).isEqualTo("fresh-access-tok")
        assertThat(persistedExpiry).isEqualTo(5600L)
        assertThat(fake.calls.size).isEqualTo(2)

        val sendBody = fake.calls[1].body!!
        val rawB64 = GmailOAuthClient.extractJsonString(sendBody, "raw")!!
        val decodedMime = String(Base64.getUrlDecoder().decode(rawB64), StandardCharsets.UTF_8)
        assertThat(decodedMime).contains("To: <me@gmail.com>\r\n")
        assertThat(decodedMime).contains("Subject: [FGA] Battle stopped (Normal): AP ran out\r\n")
        assertThat(decodedMime).contains("Content-Type: text/plain; charset=UTF-8\r\n")
        assertThat(decodedMime).contains("Line 1\r\nLine 2")
    }

    @Test
    fun `gmail oauth retries once on 401 by refreshing token`() {
        var sendAttempts = 0
        val fake = FakeHttpClient { _, url, _, _ ->
            when {
                url == GmailOAuthClient.GMAIL_SEND_ENDPOINT && sendAttempts++ == 0 ->
                    AlertHttpResponse(401, """{"error":{"message":"Invalid Credentials"}}""")
                url == GmailOAuthClient.TOKEN_ENDPOINT ->
                    AlertHttpResponse(200, """{"access_token":"recovered-tok","expires_in":1800}""")
                url == GmailOAuthClient.GMAIL_SEND_ENDPOINT ->
                    AlertHttpResponse(200, """{"id":"msg-456"}""")
                else -> AlertHttpResponse(500, "unexpected")
            }
        }

        val config = StopAlertConfig(
            enabled = true,
            method = StopAlertMethod.GoogleAccount,
            googleClientId = "cid",
            googleAccessToken = "apparently-valid-tok",
            googleRefreshToken = "refresh-tok",
            googleTokenExpiryEpochSec = 99999L,
            googleConnectedEmail = "me@gmail.com"
        )

        var refreshedTo: String? = null
        GmailOAuthClient.sendMessage(
            config = config,
            subject = "Test",
            body = "Body",
            httpClient = fake,
            nowEpochSec = 1000L,
            onTokenRefreshed = { tok, _ -> refreshedTo = tok }
        )

        assertThat(refreshedTo).isEqualTo("recovered-tok")
        assertThat(fake.calls.size).isEqualTo(3)
    }

    @Test
    fun `non-ASCII subject is UTF-8 base64 encoded and CRLF injection is stripped`() {
        val raw = GmailOAuthClient.buildRawMimeMessage(
            to = "me@gmail.com\r\nBcc: evil@example.com",
            subject = "FGO 終了\r\nInjected: yes",
            body = "Hello"
        )
        assertThat(raw).contains("To: <me@gmail.com Bcc: evil@example.com>\r\n")
        assertThat(raw).contains("Subject: =?UTF-8?B?")
        assertThat(raw).doesNotContain("\r\nInjected:")
    }
}
