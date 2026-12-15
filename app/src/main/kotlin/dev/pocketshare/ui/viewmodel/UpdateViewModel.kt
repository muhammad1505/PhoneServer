package dev.pocketshare.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.pocketshare.runtime.AppUpdater
import dev.pocketshare.runtime.AvailableUpdate
import dev.pocketshare.runtime.UpdateError
import dev.pocketshare.runtime.UpdateException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

enum class UpdatePhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    DOWNLOADED,
    FAILED,
}

data class UpdateUiState(
    val currentVersion: String = "-",
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val update: AvailableUpdate? = null,
    val apkPath: String? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val error: UpdateError? = null,
    val needsInstallPermission: Boolean = false,
)

@HiltViewModel
class UpdateViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val updater = AppUpdater(context)
    private val mutableState =
        MutableStateFlow(UpdateUiState(currentVersion = updater.currentVersionName()))
    val state: StateFlow<UpdateUiState> = mutableState.asStateFlow()

    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var awaitingInstallPermission = false

    init {
        checkForUpdates()
    }

    fun checkForUpdates() {
        val current = mutableState.value
        if (current.phase == UpdatePhase.CHECKING || current.phase == UpdatePhase.DOWNLOADING) return
        checkJob?.cancel()
        checkJob =
            viewModelScope.launch {
                mutableState.value =
                    mutableState.value.copy(
                        phase = UpdatePhase.CHECKING,
                        error = null,
                        needsInstallPermission = false,
                        downloadedBytes = 0L,
                    )
                val result = updater.checkForUpdate()
                val update = result.getOrNull()
                when {
                    result.isFailure -> {
                        val error = (result.exceptionOrNull() as? UpdateException)?.error ?: UpdateError.NETWORK
                        mutableState.value =
                            mutableState.value.copy(
                                phase = UpdatePhase.FAILED,
                                error = error,
                                update = null,
                                apkPath = null,
                            )
                    }

                    update == null -> {
                        mutableState.value =
                            mutableState.value.copy(
                                phase = UpdatePhase.UP_TO_DATE,
                                update = null,
                                apkPath = null,
                                totalBytes = 0L,
                            )
                    }

                    else -> {
                        val cached = withContext(Dispatchers.IO) { updater.cachedUpdate(update) }
                        if (cached != null) {
                            mutableState.value =
                                mutableState.value.copy(
                                    phase = UpdatePhase.DOWNLOADED,
                                    update = update,
                                    apkPath = cached.absolutePath,
                                    downloadedBytes = cached.length(),
                                    totalBytes = cached.length(),
                                )
                        } else {
                            mutableState.value =
                                mutableState.value.copy(
                                    phase = UpdatePhase.AVAILABLE,
                                    update = update,
                                    apkPath = null,
                                    downloadedBytes = 0L,
                                    totalBytes = update.sizeBytes,
                                )
                        }
                    }
                }
            }
    }

    fun downloadUpdate() {
        val update = mutableState.value.update ?: return
        val phase = mutableState.value.phase
        if (phase != UpdatePhase.AVAILABLE && phase != UpdatePhase.FAILED) return
        downloadJob?.cancel()
        downloadJob =
            viewModelScope.launch {
                mutableState.value =
                    mutableState.value.copy(
                        phase = UpdatePhase.DOWNLOADING,
                        error = null,
                        apkPath = null,
                        downloadedBytes = 0L,
                        totalBytes = update.sizeBytes,
                        needsInstallPermission = false,
                    )
                val result =
                    updater.downloadUpdate(update) { downloaded, total ->
                        mutableState.value =
                            mutableState.value.copy(
                                downloadedBytes = downloaded,
                                totalBytes = if (total > 0L) total else mutableState.value.totalBytes,
                            )
                    }
                val file = result.getOrNull()
                if (file != null) {
                    mutableState.value =
                        mutableState.value.copy(
                            phase = UpdatePhase.DOWNLOADED,
                            apkPath = file.absolutePath,
                            downloadedBytes = file.length(),
                            totalBytes = file.length(),
                        )
                } else {
                    val error = (result.exceptionOrNull() as? UpdateException)?.error ?: UpdateError.DOWNLOAD
                    mutableState.value =
                        mutableState.value.copy(
                            phase = UpdatePhase.FAILED,
                            error = error,
                            apkPath = null,
                        )
                }
            }
    }

    fun installUpdate() {
        val path = mutableState.value.apkPath ?: return
        if (!updater.canInstallPackages()) {
            awaitingInstallPermission = true
            mutableState.value = mutableState.value.copy(needsInstallPermission = true)
            updater.openInstallPermissionSettings()
            return
        }
        awaitingInstallPermission = false
        mutableState.value = mutableState.value.copy(needsInstallPermission = false)
        val result = updater.installApk(File(path))
        if (result.isFailure) {
            mutableState.value =
                mutableState.value.copy(
                    phase = UpdatePhase.FAILED,
                    error = UpdateError.INSTALL,
                )
        }
    }

    /** Retries the pending install after the user returns from the unknown-sources screen. */
    fun onResume() {
        if (!awaitingInstallPermission) return
        if (updater.canInstallPackages()) {
            awaitingInstallPermission = false
            installUpdate()
        }
    }
}
