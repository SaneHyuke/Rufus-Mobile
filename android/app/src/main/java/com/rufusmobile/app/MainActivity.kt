package com.rufusmobile.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rufusmobile.app.ui.MainScreen
import com.rufusmobile.app.ui.MainViewModel
import com.rufusmobile.app.ui.theme.RufusMobileTheme

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val ui by vm.ui.collectAsStateWithLifecycle()
            val settings by vm.settings.collectAsStateWithLifecycle()
            val history by vm.history.collectAsStateWithLifecycle()
            RufusMobileTheme {
                MainScreen(
                    ui = ui,
                    settings = settings,
                    history = history,
                    onPickImage = vm::onImagePicked,
                    onComputeHash = vm::computeHash,
                    onCancelHash = vm::cancelHash,
                    onRefreshDevices = { vm.refreshDevices() },
                    onSelectDevice = vm::selectDevice,
                    onRequestPermission = vm::requestPermissionForSelected,
                    onRequestWrite = vm::requestWriteConfirmation,
                    onConfirmWrite = vm::confirmAndWrite,
                    onDismissConfirm = vm::dismissConfirmDialog,
                    onCancelWrite = vm::cancelWrite,
                    onSetSaveHistory = vm::setSaveHistory,
                    onSetVerifyAfterWrite = vm::setVerifyAfterWrite,
                    onClearHistory = vm::clearHistory,
                    onClearStatus = vm::clearStatus,
                    onSetExpectedSha256 = vm::setExpectedSha256,
                    onVerifyExpectedHash = vm::verifyExpectedHash,
                    onSetWriteMode = vm::setWriteMode
                )
            }
        }
    }
}
