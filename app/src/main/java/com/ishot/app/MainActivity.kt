package com.ishot.app

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.SensorManager
import android.os.Bundle
import android.view.OrientationEventListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.ishot.app.audio.ShutterFeedbackEngine
import com.ishot.app.camera.Camera2Controller
import com.ishot.app.ui.CameraScreen
import com.ishot.app.ui.iShotColors

class MainActivity : ComponentActivity() {

    private lateinit var cameraController: Camera2Controller
    private lateinit var feedbackEngine: ShutterFeedbackEngine
    private var orientationListener: OrientationEventListener? = null
    private val isActivityResumed = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        cameraController = Camera2Controller(applicationContext)
        feedbackEngine = ShutterFeedbackEngine(applicationContext)
        orientationListener = object : OrientationEventListener(this, SensorManager.SENSOR_DELAY_UI) {
            override fun onOrientationChanged(orientation: Int) {
                cameraController.updateDeviceOrientation(orientation)
            }
        }

        setContent {
            var hasCameraPermission by remember {
                mutableStateOf(
                    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                )
            }

            val permissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                hasCameraPermission = granted
            }

            LaunchedEffect(Unit) {
                if (!hasCameraPermission) {
                    permissionLauncher.launch(Manifest.permission.CAMERA)
                }
            }

            if (hasCameraPermission) {
                CameraScreen(
                    controller = cameraController,
                    feedbackEngine = feedbackEngine,
                    isActive = isActivityResumed.value
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(iShotColors.ObsidianBlack)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "iShot 需要相机权限",
                        color = iShotColors.SilverCream,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "用于实时胶片取景、硬件参数直通与原生高分辨率直出。",
                        color = iShotColors.SecondaryAsh,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        colors = ButtonDefaults.buttonColors(containerColor = iShotColors.FilmAmber)
                    ) {
                        Text("授予相机权限", color = iShotColors.ObsidianBlack, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isActivityResumed.value = true
        orientationListener?.enable()
        cameraController.validateLastSavedPhoto()
    }

    override fun onPause() {
        isActivityResumed.value = false
        orientationListener?.disable()
        cameraController.stop()
        super.onPause()
    }

    override fun onDestroy() {
        cameraController.release()
        feedbackEngine.release()
        super.onDestroy()
    }
}
