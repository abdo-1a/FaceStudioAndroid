package com.facestudio.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.facestudio.core.deviceprofile.DeviceProfileCatalog

private val FaceStudioDarkColors = darkColorScheme(
    primary = Color(0xFF00D4FF),
    background = Color(0xFF0B0E14),
    surface = Color(0xFF141923),
    onBackground = Color(0xFFE6ECF5),
    onSurface = Color(0xFFE6ECF5),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = FaceStudioDarkColors) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        val catalog = remember { DeviceProfileCatalog.builtIn() }
                        var selectedId by remember { mutableStateOf("huawei_watch_fit_5_pro") }
                        DeviceProfileSelector(
                            profiles = catalog.profiles,
                            selectedProfileId = selectedId,
                            onSelect = { selectedId = it.id },
                        )
                    }
                }
            }
        }
    }
}
