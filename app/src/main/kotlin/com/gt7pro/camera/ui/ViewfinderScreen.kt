package com.gt7pro.camera.ui

import androidx.compose.foundation.AndroidExternalSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gt7pro.camera.mvi.CameraIntent
import com.gt7pro.camera.mvi.CameraViewModel
import com.gt7pro.camera.mvi.CaptureMode

@Composable
fun ViewfinderScreen(viewModel: CameraViewModel) {
    val state by viewModel.uiState.collectAsState()

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (state.permissionsGranted) {
            AndroidExternalSurface(
                modifier = Modifier.fillMaxSize()
            ) {
                onSurface { surface, _, _ ->
                    viewModel.onPreviewSurfaceReady(surface)
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 16.dp)
            ) {
                items(CaptureMode.entries) { mode ->
                    val selected = mode == state.activeMode
                    Text(
                        text = mode.label,
                        color = if (selected) Color(0xFFFFD54F) else Color.White,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .background(
                                if (selected) Color.White.copy(alpha = 0.15f) else Color.Transparent,
                                RoundedCornerShape(16.dp)
                            )
                            .clickable { viewModel.onIntent(CameraIntent.SelectMode(mode)) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Box(
                modifier = Modifier
                    .size(72.dp)
                    .background(
                        if (state.isRecording) Color.Red else Color.White,
                        CircleShape
                    )
                    .clickable { viewModel.onIntent(CameraIntent.ToggleRecording) }
            )
        }
    }
}
