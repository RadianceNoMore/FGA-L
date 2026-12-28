package io.github.fate_grand_automata.runner

import android.app.Service
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.widget.Toast
import dagger.hilt.EntryPoints
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.scopes.ServiceScoped
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.accessibility.TapperService
import io.github.fate_grand_automata.di.script.ScriptComponent
import io.github.fate_grand_automata.di.script.ScriptComponentBuilder
import io.github.fate_grand_automata.di.script.ScriptEntryPoint
import io.github.fate_grand_automata.di.service.ServiceCoroutineScope
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.entrypoints.AutoCEBomb
import io.github.fate_grand_automata.scripts.entrypoints.AutoFriendGacha
import io.github.fate_grand_automata.scripts.entrypoints.AutoGiftBox
import io.github.fate_grand_automata.scripts.entrypoints.AutoLottery
import io.github.fate_grand_automata.scripts.entrypoints.AutoServantLevel
import io.github.fate_grand_automata.scripts.entrypoints.AutoSkillLevel
import io.github.fate_grand_automata.scripts.entrypoints.SupportImageMaker
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.alerts.ScriptExitClassifier
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.fate_grand_automata.ui.exit.BattleExit
import io.github.fate_grand_automata.ui.launcher.ScriptLauncher
import io.github.fate_grand_automata.ui.launcher.ScriptLauncherResponse
import io.github.fate_grand_automata.ui.runner.ScriptRunnerUIState
import io.github.fate_grand_automata.ui.runner.ScriptRunnerUIStateHolder
import io.github.fate_grand_automata.ui.support_img_namer.showSupportImageNamer
import io.github.fate_grand_automata.util.FakedComposeView
import io.github.fate_grand_automata.util.ImageLoader
import io.github.fate_grand_automata.util.KnownException
import io.github.fate_grand_automata.util.ScriptMessages
import io.github.fate_grand_automata.util.ScriptState
import io.github.fate_grand_automata.util.StopAlertNotifier
import io.github.fate_grand_automata.util.StorageProvider
import io.github.fate_grand_automata.util.messageAndStackTrace
import io.github.fate_grand_automata.util.set
import io.github.fate_grand_automata.util.showOverlayDialog
import io.github.lib_automata.EntryPoint
import io.github.lib_automata.OcrService
import io.github.lib_automata.ScreenshotService
import io.github.lib_automata.ScriptAbortException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds

@ServiceScoped
class ScriptManager @Inject constructor(
    private val service: Service,
    @param:ApplicationContext private val context: Context,
    private val imageLoader: ImageLoader,
    private val preferences: IPreferences,
    private val prefsCore: PrefsCore,
    private val storageProvider: StorageProvider,
    private val messages: ScriptMessages,
    private val uiStateHolder: ScriptRunnerUIStateHolder,
    private val clipboardManager: ClipboardManager,
    private val messageBox: ScriptRunnerMessageBox,
    @param:ServiceCoroutineScope private val scope: CoroutineScope,
    private val launcherResponseHandler: ScriptLauncherResponseHandler,
    private val stopAlertNotifier: StopAlertNotifier
) {
    var scriptState: ScriptState = ScriptState.Stopped
        private set

    private var activeScriptMode: ScriptModeEnum? = null

    /**
     * The OCR engine belonging to the current [ScriptComponent]. Held so its native Tesseract
     * context can be freed as soon as the run ends instead of waiting on the finalizer.
     */
    private var ocrService: OcrService? = null

    fun releaseOcrService() {
        ocrService?.let {
            ocrService = null
            runCatching { it.close() }
                .onFailure { e -> Timber.w(e, "Failed to release the OCR service") }
        }
    }

    private suspend fun showBattleExit(
        context: Context,
        exception: AutoBattle.ExitException
    ) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine<Unit> { continuation ->
            var dialog: DialogInterface? = null

            val composeView = FakedComposeView(context) {
                BattleExit(
                    exception = exception,
                    prefs = preferences,
                    prefsCore = prefsCore,
                    onClose = { dialog?.dismiss() },
                    onCopy = {
                        clipboardManager.set(context, exception)
                    }
                )
            }

            dialog = showOverlayDialog(context) {
                setView(composeView.view)

                setOnDismissListener {
                    composeView.close()
                    continuation.resume(Unit)
                }
            }
        }
    }

    private fun onScriptExit(e: Exception) = scope.launch {
        uiStateHolder.uiState = ScriptRunnerUIState.Idle
        uiStateHolder.isPlayButtonEnabled = false
        imageLoader.clearSupportCache()
        releaseOcrService()

        // Stop recording
        scriptState.let { state ->
            if (state is ScriptState.Started) {
                scriptState = ScriptState.Stopping(state)
            }

            val recording = when (state) {
                ScriptState.Stopped -> null
                is ScriptState.Started -> state.recording
                is ScriptState.Stopping -> state.start.recording
            }

            if (recording != null) {
                // A little bit of delay so the exit message can be recorded
                launch {
                    try {
                        delay(500.milliseconds)
                        withContext(Dispatchers.Main) {
                            recording.close()
                        }
                    } catch (e: Exception) {
                        val msg = context.getString(R.string.cannot_stop_recording)
                        Timber.e(e, msg)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(service, "${msg}: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    }

                    uiStateHolder.isRecording = false
                }
            }
        }

        val scriptExitedString by lazy { context.getString(R.string.script_exited) }

        val stopMode = activeScriptMode ?: preferences.scriptMode
        activeScriptMode = null
        val (alertReason, alertDetails) = describeExitForAlert(e)
        val stopEvent = ScriptExitClassifier.classify(
            e = e,
            activeMode = stopMode,
            reasonSummary = alertReason,
            details = alertDetails,
            isKnownError = e is KnownException
        )
        scope.launch(Dispatchers.IO) {
            stopAlertNotifier.sendIfEnabled(stopEvent)
        }

        when (e) {
            is SupportImageMaker.ExitException -> {
                when (e.reason) {
                    SupportImageMaker.ExitReason.NotFound -> {
                        val msg = context.getString(R.string.support_img_maker_not_found)

                        messages.notify(msg)
                        messageBox.show(scriptExitedString, msg)
                    }

                    SupportImageMaker.ExitReason.Success -> showSupportImageNamer(context, storageProvider)
                }
            }

            is AutoLottery.ExitException -> {
                val msg = when (e.reason) {
                    AutoLottery.ExitReason.PresentBoxFull -> context.getString(R.string.present_box_full)
                    AutoLottery.ExitReason.RanOutOfCurrency -> context.getString(R.string.lottery_currency_depleted)
                    AutoLottery.ExitReason.NavigationFailed -> context.getString(R.string.lottery_navigation_failed)
                }

                messages.notify(msg)
                messageBox.show(scriptExitedString, msg)
            }

            is AutoGiftBox.ExitException -> {
                val msg = when (val reason = e.reason) {
                    is AutoGiftBox.ExitReason.CannotSelectAnyMore -> context.getString(
                        R.string.picked_exp_stacks,
                        reason.pickedStacks,
                        reason.pickedGoldEmbers
                    )

                    AutoGiftBox.ExitReason.NoEmbersFound -> context.getString(R.string.no_embers_found)
                    AutoGiftBox.ExitReason.CannotVerifyReceipt -> context.getString(R.string.gift_box_receipt_unverified)
                    AutoGiftBox.ExitReason.FilterFailed -> context.getString(R.string.gift_box_filter_failed)
                    AutoGiftBox.ExitReason.SelectionNotEmpty -> context.getString(R.string.gift_box_selection_not_empty)
                    AutoGiftBox.ExitReason.SelectionFailed -> context.getString(R.string.gift_box_selection_failed)
                    AutoGiftBox.ExitReason.UnclearEmber -> context.getString(R.string.gift_box_unclear_ember)
                    AutoGiftBox.ExitReason.ScanLimitReached -> context.getString(R.string.gift_box_scan_incomplete)
                }

                messages.notify(msg)
                messageBox.show(scriptExitedString, msg)
            }

            is AutoFriendGacha.ExitException -> {
                val msg = when (val reason = e.reason) {
                    AutoFriendGacha.ExitReason.InventoryFull -> context.getString(R.string.inventory_full)
                    is AutoFriendGacha.ExitReason.Limit -> context.getString(R.string.times_rolled, reason.count)
                }

                messages.notify(msg)
                messageBox.show(scriptExitedString, msg)
            }

            is AutoBattle.ExitException -> {
                preferences.hidePlayButton = false

                if (e.reason !is AutoBattle.ExitReason.Abort) {
                    messages.notify(scriptExitedString)
                }

                showBattleExit(service, e)
            }
            is AutoServantLevel.ExitException -> {
                val msg = when (val reason = e.reason) {
                    AutoServantLevel.ExitReason.NoServantSelected ->
                        context.getString(R.string.servant_enhancement_none_selected)

                    is AutoServantLevel.ExitReason.Unexpected -> {
                        e.let {
                            "${context.getString(R.string.unexpected_error)}: ${reason.exception.message}"
                        }
                    }

                    AutoServantLevel.ExitReason.MaxLevelAchieved ->
                        context.getString(R.string.servant_enhancement_max_level)

                    AutoServantLevel.ExitReason.NoEmbersOrQPLeft ->
                        context.getString(R.string.servant_enhancement_no_embers_or_qp_left)

                    AutoServantLevel.ExitReason.Abort ->
                        context.getString(R.string.servant_enhancement_aborted)

                    AutoServantLevel.ExitReason.RedirectAscension ->
                        context.getString(R.string.servant_enhancement_redirect_ascension_success)
                    AutoServantLevel.ExitReason.RedirectGrail ->
                        context.getString(R.string.servant_enhancement_redirect_grail_success)

                    AutoServantLevel.ExitReason.UnableToPerformAscension ->
                        context.getString(R.string.servant_enhancement_perform_ascension_failed)
                    AutoServantLevel.ExitReason.UnableToPerformPalingenesis ->
                        context.getString(R.string.servant_enhancement_perform_grail_failed)
                    AutoServantLevel.ExitReason.ReturnToLevelFailed ->
                        context.getString(R.string.servant_enhancement_return_to_level_failed)
                    is AutoServantLevel.ExitReason.AscensionLimitReached ->
                        context.getString(R.string.servant_enhancement_ascension_limit_reached, reason.count)
                }
                messageBox.show(scriptExitedString, msg)
            }

            is AutoSkillLevel.ExitException -> {
                messageBox.show(scriptExitedString, formatSkillLevelExit(context, e))
            }

            is ScriptAbortException -> {
                // user aborted. do nothing
            }

            is AutoCEBomb.ExitException -> {
                val msg = when (e.reason) {
                    AutoCEBomb.ExitReason.NoSuitableTargetCEFound -> context.getString(R.string.error_no_suitable_target_ce_found)
                }

                messages.notify(msg)
                messageBox.show(scriptExitedString, msg)
            }

            is KnownException -> {
                messages.notify(scriptExitedString)

                messageBox.show(scriptExitedString, e.reason.msg(context))
            }

            else -> {
                println(e.messageAndStackTrace)

                val msg = context.getString(R.string.unexpected_error)
                messages.notify(msg)

                messageBox.show(msg, e.messageAndStackTrace, e)
            }
        }

        scriptState = ScriptState.Stopped
        delay(250.milliseconds)
        uiStateHolder.isPlayButtonEnabled = true
    }

    private fun getEntryPoint(entryPoint: ScriptEntryPoint): EntryPoint =
        when (preferences.scriptMode) {
            ScriptModeEnum.Battle -> entryPoint.battle()
            ScriptModeEnum.FP -> entryPoint.fp()
            ScriptModeEnum.Lottery -> entryPoint.lottery()
            ScriptModeEnum.PresentBox -> entryPoint.giftBox()
            ScriptModeEnum.SupportImageMaker -> entryPoint.supportImageMaker()
            ScriptModeEnum.CEBomb -> entryPoint.ceBomb()
            ScriptModeEnum.ServantLevel -> entryPoint.servantLevel()
            ScriptModeEnum.SkillLevel -> entryPoint.skillLevel()
        }

    enum class PauseAction {
        Pause, Resume, Toggle
    }

    fun pause(action: PauseAction): Boolean {
        scriptState.let { state ->
            if (state is ScriptState.Started) {
                if (state.paused && action != PauseAction.Pause) {
                    uiStateHolder.uiState = ScriptRunnerUIState.Running
                    state.entryPoint.exitManager.resume()

                    state.paused = false

                    return true
                } else if (!state.paused && action != PauseAction.Resume) {
                    state.entryPoint.exitManager.pause()
                    uiStateHolder.uiState = ScriptRunnerUIState.Paused(state.entryPoint.pausedStatus())

                    state.paused = true

                    return true
                }
            }
        }

        return false
    }

    /**
     * Sets [IPreferences.gameServer] from the Game Server setting.
     *
     * @return false if the setting is auto-detect and no FGO app has been detected,
     * in which case the server is left unchanged.
     */
    private fun updateGameServer(): Boolean {
        val server = prefsCore.gameServerRaw.get()

        if (server == PrefsCore.GAME_SERVER_AUTO_DETECT) {
            val detected = TapperService.instance?.detectedFgoServer
                ?: return false

            Timber.d("Using auto-detected Game Server: $detected")
            preferences.gameServer = detected

            return true
        }

        preferences.gameServer =
            try {
                GameServers.deserialize(server)?.also {
                    Timber.d("Using Game Server: $it")
                } ?: GameServers.default
            } catch (e: Exception) {
                Timber.e(e, "Game Server: Falling back to NA")

                GameServers.default
            }

        return true
    }

    fun startScript(
        context: Context,
        screenshotService: ScreenshotService,
        componentBuilder: ScriptComponentBuilder
    ) {
        val isGameServerKnown = updateGameServer()

        if (scriptState !is ScriptState.Stopped) {
            return
        }

        if (!isGameServerKnown) {
            Timber.w("Game Server: auto-detect found no FGO app, not starting")

            scope.launch {
                messageBox.show(
                    context.getString(R.string.p_game_server),
                    context.getString(
                        R.string.error_game_server_not_detected,
                        context.getString(R.string.p_more_options),
                        context.getString(R.string.p_script_mode_battle),
                        context.getString(R.string.p_game_server)
                    )
                )
            }

            return
        }

        uiStateHolder.isPlayButtonEnabled = false

        val scriptComponent = componentBuilder
            .screenshotService(screenshotService)
            .build()

        val hiltEntryPoint = EntryPoints.get(scriptComponent, ScriptEntryPoint::class.java)

        // A fresh ScriptComponent means a fresh OCR engine; drop the previous one first
        releaseOcrService()
        ocrService = hiltEntryPoint.ocrService()

        scope.launch {
            /*
             * Screen detection needs a screenshot, which can fail when the projection never
             * delivered a frame. Don't let that take the whole app down.
             */
            val detectedMode = try {
                hiltEntryPoint.autoDetect().get()
            } catch (e: Exception) {
                Timber.e(e, "Screen detection failed")

                val msg = if (e is KnownException)
                    e.reason.msg(context)
                else "${context.getString(R.string.unexpected_error)}: ${e.message}"

                uiStateHolder.isPlayButtonEnabled = true
                releaseOcrService()

                messageBox.show(context.getString(R.string.unexpected_error), msg)

                return@launch
            }

            val resp = scriptPicker(context, detectedMode)

            uiStateHolder.isPlayButtonEnabled = true
            launcherResponseHandler.handle(resp)

            if (resp !is ScriptLauncherResponse.Cancel) {
                delay(500.milliseconds)
                runEntryPoint(
                    screenshotService = screenshotService,
                    entryPointProvider = {
                        getEntryPoint(hiltEntryPoint).also { entryPoint ->
                            if (entryPoint is AutoServantLevel && resp is ScriptLauncherResponse.ServantEnhancement) {
                                entryPoint.ascensionLimit = resp.ascensionLimit
                                entryPoint.shouldPerformGrail = resp.performGrail
                            }
                            if (entryPoint is AutoSkillLevel && resp is ScriptLauncherResponse.SkillEnhancement) {
                                entryPoint.skillConfigs = resp.skills
                            }
                        }
                    }
                )
            } else {
                // onScriptExit never runs on this path
                releaseOcrService()
            }
        }
    }

    fun stopScript() {
        scriptState.let { state ->
            if (state is ScriptState.Started) {
                uiStateHolder.isPlayButtonEnabled = false
                scriptState = ScriptState.Stopping(state)
                state.entryPoint.stop()
            }
        }
    }

    private suspend fun runEntryPoint(screenshotService: ScreenshotService, entryPointProvider: () -> EntryPoint) {
        if (scriptState !is ScriptState.Stopped) {
            return
        }

        val recording = try {
            if (preferences.recordScreen) {
                withContext(Dispatchers.Main) {
                    screenshotService.startRecording()
                }
            } else null
        } catch (e: Exception) {
            val msg = context.getString(R.string.cannot_start_recording)
            Timber.e(e, msg)
            withContext(Dispatchers.Main) {
                Toast.makeText(service, "${msg}: ${e.message}", Toast.LENGTH_SHORT).show()
            }

            null
        }

        activeScriptMode = preferences.scriptMode
        val entryPoint = entryPointProvider().apply {
            scriptExitListener = { onScriptExit(it) }
        }

        scriptState = ScriptState.Started(entryPoint, recording)
        uiStateHolder.uiState = ScriptRunnerUIState.Running

        if (recording != null) {
            uiStateHolder.isRecording = true
        }

        entryPoint.run()
    }

    private suspend fun scriptPicker(
        context: Context,
        detectedMode: ScriptModeEnum
    ) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine<ScriptLauncherResponse> { continuation ->

            var dialog: DialogInterface? = null

            val composeView = FakedComposeView(context) {
                ScriptLauncher(
                    scriptMode = detectedMode,
                    onResponse = {
                        continuation.resume(it)
                        dialog?.dismiss()
                    },
                    prefs = preferences,
                    prefsCore = prefsCore
                )
            }

            dialog = showOverlayDialog(context) {
                setView(composeView.view)

                setOnDismissListener {
                    uiStateHolder.isPlayButtonEnabled = true
                    composeView.close()
                    try {
                        continuation.resume(ScriptLauncherResponse.Cancel)
                    } catch (e: IllegalStateException) {
                        // Ignore exception on resuming twice
                    }
                }
            }
        }
    }

    private fun describeExitForAlert(e: Exception): Pair<String, String?> = when (e) {
        is SupportImageMaker.ExitException -> when (e.reason) {
            SupportImageMaker.ExitReason.NotFound -> context.getString(R.string.support_img_maker_not_found) to null
            SupportImageMaker.ExitReason.Success -> "Support images captured" to null
        }

        is AutoLottery.ExitException -> when (e.reason) {
            AutoLottery.ExitReason.PresentBoxFull -> context.getString(R.string.present_box_full) to null
            AutoLottery.ExitReason.RanOutOfCurrency -> context.getString(R.string.lottery_currency_depleted) to null
            AutoLottery.ExitReason.NavigationFailed -> context.getString(R.string.lottery_navigation_failed) to null
        }

        is AutoGiftBox.ExitException -> when (val reason = e.reason) {
            is AutoGiftBox.ExitReason.CannotSelectAnyMore -> context.getString(
                R.string.picked_exp_stacks,
                reason.pickedStacks,
                reason.pickedGoldEmbers
            ) to null
            AutoGiftBox.ExitReason.NoEmbersFound -> context.getString(R.string.no_embers_found) to null
            AutoGiftBox.ExitReason.CannotVerifyReceipt -> context.getString(R.string.gift_box_receipt_unverified) to null
            AutoGiftBox.ExitReason.FilterFailed -> context.getString(R.string.gift_box_filter_failed) to null
            AutoGiftBox.ExitReason.SelectionNotEmpty -> context.getString(R.string.gift_box_selection_not_empty) to null
            AutoGiftBox.ExitReason.SelectionFailed -> context.getString(R.string.gift_box_selection_failed) to null
            AutoGiftBox.ExitReason.UnclearEmber -> context.getString(R.string.gift_box_unclear_ember) to null
            AutoGiftBox.ExitReason.ScanLimitReached -> context.getString(R.string.gift_box_scan_incomplete) to null
        }

        is AutoFriendGacha.ExitException -> when (val reason = e.reason) {
            AutoFriendGacha.ExitReason.InventoryFull -> context.getString(R.string.inventory_full) to null
            is AutoFriendGacha.ExitReason.Limit -> context.getString(R.string.times_rolled, reason.count) to null
        }

        is AutoBattle.ExitException -> formatBattleExitForAlert(e)

        is AutoServantLevel.ExitException -> when (val reason = e.reason) {
            AutoServantLevel.ExitReason.NoServantSelected -> context.getString(R.string.servant_enhancement_none_selected) to null
            is AutoServantLevel.ExitReason.Unexpected ->
                "${context.getString(R.string.unexpected_error)}: ${reason.exception.message}" to reason.exception.messageAndStackTrace
            AutoServantLevel.ExitReason.MaxLevelAchieved -> context.getString(R.string.servant_enhancement_max_level) to null
            AutoServantLevel.ExitReason.NoEmbersOrQPLeft -> context.getString(R.string.servant_enhancement_no_embers_or_qp_left) to null
            AutoServantLevel.ExitReason.Abort -> context.getString(R.string.servant_enhancement_aborted) to null
            AutoServantLevel.ExitReason.RedirectAscension -> context.getString(R.string.servant_enhancement_redirect_ascension_success) to null
            AutoServantLevel.ExitReason.RedirectGrail -> context.getString(R.string.servant_enhancement_redirect_grail_success) to null
            AutoServantLevel.ExitReason.UnableToPerformAscension -> context.getString(R.string.servant_enhancement_perform_ascension_failed) to null
            AutoServantLevel.ExitReason.UnableToPerformPalingenesis -> context.getString(R.string.servant_enhancement_perform_grail_failed) to null
            AutoServantLevel.ExitReason.ReturnToLevelFailed -> context.getString(R.string.servant_enhancement_return_to_level_failed) to null
            is AutoServantLevel.ExitReason.AscensionLimitReached ->
                context.getString(R.string.servant_enhancement_ascension_limit_reached, reason.count) to null
        }

        is AutoSkillLevel.ExitException -> formatSkillLevelExit(context, e) to null

        is ScriptAbortException -> context.getString(R.string.stopped_by_user) to null

        is AutoCEBomb.ExitException -> when (e.reason) {
            AutoCEBomb.ExitReason.NoSuitableTargetCEFound -> context.getString(R.string.error_no_suitable_target_ce_found) to null
        }

        is KnownException -> e.reason.msg(context) to null

        else -> context.getString(R.string.unexpected_error) to e.messageAndStackTrace
    }

    private fun formatBattleExitForAlert(e: AutoBattle.ExitException): Pair<String, String?> = when (val reason = e.reason) {
        AutoBattle.ExitReason.Abort -> context.getString(R.string.stopped_by_user) to null
        is AutoBattle.ExitReason.Unexpected -> {
            val cause = reason.cause
            if (cause is KnownException) {
                cause.reason.msg(context) to null
            } else {
                "${context.getString(R.string.unexpected_error)}: ${cause?.message}" to cause?.messageAndStackTrace
            }
        }
        AutoBattle.ExitReason.CEGet -> context.getString(R.string.ce_get) to null
        is AutoBattle.ExitReason.LimitCEs -> context.getString(R.string.ces_dropped, reason.count) to null
        is AutoBattle.ExitReason.LimitMaterials -> context.getString(R.string.mats_farmed, reason.count) to null
        AutoBattle.ExitReason.WithdrawDisabled -> context.getString(R.string.withdraw_disabled) to null
        AutoBattle.ExitReason.APRanOut -> context.getString(R.string.script_msg_ap_ran_out) to null
        AutoBattle.ExitReason.InventoryFull -> context.getString(R.string.inventory_full) to null
        is AutoBattle.ExitReason.LimitRuns -> context.getString(R.string.times_ran, reason.count) to null
        AutoBattle.ExitReason.SupportSelectionManual -> context.getString(R.string.support_selection_manual) to null
        AutoBattle.ExitReason.SupportSelectionPreferredNotSet -> context.getString(R.string.support_selection_preferred_not_set) to null
        is AutoBattle.ExitReason.SkillCommandParseError -> "AutoSkill parse error" to reason.cause?.message
        is AutoBattle.ExitReason.CardPriorityParseError -> "Card priority parse error" to reason.msg
        AutoBattle.ExitReason.FirstClearRewards -> context.getString(R.string.first_clear_rewards) to null
        AutoBattle.ExitReason.Paused -> context.getString(R.string.script_paused) to null
        AutoBattle.ExitReason.StopAfterThisRun -> context.getString(R.string.stop_after_this_run) to null
        AutoBattle.ExitReason.OutOfCommandSpells -> context.getString(R.string.p_stop_on_out_of_command_spell) to null
        AutoBattle.ExitReason.FormationRestriction -> context.getString(R.string.formation_restriction_detected) to null
        AutoBattle.ExitReason.AutoSetupRequired -> context.getString(R.string.auto_setup_required) to null
    }

    fun showStatus(status: Exception) {
        if (status is AutoBattle.ExitException) {
            scope.launch { showBattleExit(service, status) }
        }
    }
}
