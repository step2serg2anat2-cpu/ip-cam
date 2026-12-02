package com.example.ipcamtv.player

import android.content.Context
import com.example.ipcamtv.settings.PlayerEngine

object PlayerFactory {
    fun create(
        context: Context,
        engine: PlayerEngine,
        onState: (ConnectionState, String) -> Unit,
        onVideoSize: (width: Int, height: Int, pixelRatio: Float) -> Unit,
    ): CameraPlayer = when (engine) {
        PlayerEngine.MEDIA3 -> RtspPlayerManager(context, onState, onVideoSize)
        PlayerEngine.VLC -> VlcPlayerManager(context, onState, onVideoSize)
    }
}
