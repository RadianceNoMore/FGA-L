package io.github.fate_grand_automata.ui.more

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.util.StopAlertNotifier
import io.github.fate_grand_automata.util.StorageProvider
import io.github.fate_grand_automata.util.SupportImageExtractor
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class MoreOptionsViewModel @Inject constructor(
    val storageProvider: StorageProvider,
    val prefsCore: PrefsCore,
    private val stopAlertNotifier: StopAlertNotifier
) : ViewModel() {
    val storageSummary: MutableState<String?> = mutableStateOf(null)
    val extractSummary: MutableState<String> = mutableStateOf("")

    val testAlertSending: MutableState<Boolean> = mutableStateOf(false)
    val testAlertStatus: MutableState<String> = mutableStateOf("")

    val googleAuthInProgress: MutableState<Boolean> = mutableStateOf(false)
    val googleAuthStatus: MutableState<String> = mutableStateOf("")

    init {
        storageSummary.value = storageProvider.rootDirName
    }

    fun performSupportImageExtraction(context: Context) = viewModelScope.launch {
        // TODO: Translate
        extractSummary.value = "Extracting ..."

        val msg = try {
            SupportImageExtractor(context, storageProvider).extract()

            context.getString(R.string.support_imgs_extracted)
        } catch (e: Exception) {
            context.getString(R.string.support_imgs_extract_failed).also { msg ->
                Timber.e(e, msg)
            }
        }

        extractSummary.value = msg
    }

    fun pickedDirectory(uri: Uri?) {
        if (uri != null) {
            storageProvider.setRoot(uri)

            storageSummary.value = storageProvider.rootDirName
        }
    }

    fun sendTestAlert() {
        if (testAlertSending.value) return
        viewModelScope.launch {
            testAlertSending.value = true
            testAlertStatus.value = "Sending test alert..."
            val result = stopAlertNotifier.sendTestAlert()
            testAlertStatus.value = result.fold(
                onSuccess = { "Test alert sent successfully." },
                onFailure = { e -> "Failed: ${e.message ?: e::class.simpleName}" }
            )
            testAlertSending.value = false
        }
    }

    fun connectGoogleAccount(context: Context) {
        if (googleAuthInProgress.value) return
        viewModelScope.launch {
            googleAuthInProgress.value = true
            googleAuthStatus.value = "Waiting for Google sign-in in browser..."
            val result = stopAlertNotifier.connectGoogleAccount { authUrl ->
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
            googleAuthStatus.value = result.fold(
                onSuccess = { email -> "Connected as $email" },
                onFailure = { e -> "Sign-in failed: ${e.message ?: e::class.simpleName}" }
            )
            googleAuthInProgress.value = false
        }
    }

    fun disconnectGoogleAccount() {
        stopAlertNotifier.disconnectGoogleAccount()
        googleAuthStatus.value = "Disconnected Google account."
    }
}
