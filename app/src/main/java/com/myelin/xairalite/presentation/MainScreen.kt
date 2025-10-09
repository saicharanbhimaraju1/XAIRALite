package com.myelin.xairalite

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.ImageRequest
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import com.example.carassistant.R
import com.myelin.xairalite.presentation.MainScreenUiState
import com.myelin.xairalite.presentation.RecordingState

@OptIn(ExperimentalStdlibApi::class)
@Composable
fun MainScreen(
    uiState: MainScreenUiState,
    modifier: Modifier = Modifier,
    onStartListening: ((BERTVoiceCommand) -> Unit) -> Unit
) {
    var voiceCommands by remember { mutableStateOf<List<BERTVoiceCommand>>(emptyList()) }
    var processingTime by remember { mutableStateOf(0L) }

    val context = LocalContext.current

    val decoderFactory = remember {
        if (Build.VERSION.SDK_INT >= 28) ImageDecoderDecoder.Factory()
        else GifDecoder.Factory()
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Background image
        Image(
            painter = painterResource(id = R.drawable.background_un),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop
        )

        // Center content (GIF + Button)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.Center),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Animated GIF
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(getGifResourceId(uiState.currentGif))
                    .decoderFactory(decoderFactory)
                    .allowHardware(false)
                    .crossfade(false)
                    .build(),
                contentDescription = uiState.currentGif,
                modifier = Modifier.size(300.dp)
            )

            // Mic button
            TransparentImageButton(
                text = uiState.buttonText,
                onClick = {
                    if (uiState.recordingState != RecordingState.Recording) {
                        val startTime = System.currentTimeMillis()
                        onStartListening { command ->
                            voiceCommands = voiceCommands + command
                            processingTime = System.currentTimeMillis() - startTime
                        }
                    }
                },
                enabled = uiState.recordingState != RecordingState.Processing
            )
        }
    }
}

@Composable
fun TransparentImageButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean
) {
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .width(350.dp)
            .height(250.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
    ) {
        Image(
            painter = painterResource(id = R.drawable.button_u),
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        androidx.compose.material3.Text(
            text = text,
            fontSize = 24.sp,
            color = Color.Black,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.Center)
        )
    }
}

private fun getGifResourceId(gifName: String): Int {
    return when (gifName) {
        "hi" -> R.drawable.standby_u
        "listening" -> R.drawable.listening_u
        "thinking" -> R.drawable.fetching_u
        "speaking" -> R.drawable.speaking_v2_u
        else -> R.drawable.standby_u
    }
}
