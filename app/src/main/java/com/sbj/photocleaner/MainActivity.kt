package com.sbj.photocleaner

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class Access { None, Partial, Full }

class MainActivity : ComponentActivity() {
    private val vm: PhotoViewModel by viewModels()
    private var access by mutableStateOf(Access.None)
    private var asked = false

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked = true
        updateAccess()
    }
    private val systemLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.onSystemResult(it.resultCode == RESULT_OK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                val snackbar = remember { SnackbarHostState() }
                LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
                LaunchedEffect(Unit) {
                    vm.systemRequests.collect { systemLauncher.launch(IntentSenderRequest.Builder(it).build()) }
                }
                BackHandler(vm.screens.size > 1) { vm.back() }
                Surface(Modifier.fillMaxSize()) {
                    Box {
                        if (access == Access.None) PermissionScreen(::requestAccess)
                        else Column {
                            Box(Modifier.weight(1f)) { AppContent(vm) }
                            if (access == Access.Partial) Surface(color = MaterialTheme.colorScheme.tertiaryContainer) {
                                TextButton(::requestAccess, Modifier.fillMaxWidth().navigationBarsPadding()) {
                                    Text("일부 사진만 허용된 상태예요. 눌러서 모두 허용하기")
                                }
                            }
                        }
                        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 64.dp))
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        updateAccess()
    }

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun updateAccess() {
        access = when {
            Build.VERSION.SDK_INT < 33 ->
                if (granted(Manifest.permission.READ_EXTERNAL_STORAGE)) Access.Full else Access.None
            granted(Manifest.permission.READ_MEDIA_IMAGES) && granted(Manifest.permission.READ_MEDIA_VIDEO) -> Access.Full
            granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VIDEO) -> Access.Partial
            Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> Access.Partial
            else -> Access.None
        }
        if (access != Access.None) vm.refresh()
    }

    private fun requestAccess() {
        val main = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE
        // 두 번 거절하면 시스템이 창을 띄우지 않으므로 설정 화면으로 보낸다
        if (asked && !shouldShowRequestPermissionRationale(main)) {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
            )
            return
        }
        val permissions = buildList {
            if (Build.VERSION.SDK_INT >= 33) {
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_VIDEO)
            } else add(Manifest.permission.READ_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT >= 34) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            add(Manifest.permission.ACCESS_MEDIA_LOCATION)
        }
        permissionLauncher.launch(permissions.toTypedArray())
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        if (isSystemInDarkTheme()) darkColorScheme(
            primary = Color(0xFF7FD6BD), onPrimary = Color(0xFF00382C),
            primaryContainer = Color(0xFF155343), onPrimaryContainer = Color(0xFFBDF2E1),
        ) else lightColorScheme(
            primary = Color(0xFF1F6F5C), onPrimary = Color.White,
            primaryContainer = Color(0xFFC3EFE1), onPrimaryContainer = Color(0xFF00201A),
        ),
        content = content,
    )
}

@Composable
fun PermissionScreen(onRequest: () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(28.dp),
        Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text("사진정리", style = MaterialTheme.typography.headlineLarge)
        Text("중복·흐린 사진을 찾고 날짜와 장소별 폴더로 정리하려면 사진과 동영상 접근 권한이 필요해요. ‘모두 허용’을 골라 주세요.")
        Text("사진은 폰 밖으로 전송되지 않아요. 장소 이름을 찾을 때만 촬영 좌표의 대략적인 위치를 휴대폰의 주소 서비스에 물어봐요.")
        Button(onRequest, Modifier.fillMaxWidth()) { Text("권한 허용하기") }
    }
}
