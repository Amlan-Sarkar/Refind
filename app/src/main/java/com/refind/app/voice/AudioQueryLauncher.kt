package com.refind.app.voice

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

object AudioQueryLauncher {

    fun isOnDeviceEngineAvailable(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }
                .getOrDefault(false)
        } else {
            false
        }
    }

    fun isAnyVoiceInputAvailable(context: Context): Boolean {
        val intent = buildRecognizerIntent(context)
        return intent.resolveActivity(context.packageManager) != null
    }

    fun buildRecognizerIntent(context: Context): Intent {
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(
                RecognizerIntent.EXTRA_PROMPT,
                "Speak what you remember, like electricity bill or registration PDF"
            )
        }
    }

    fun extractSpokenQuery(resultCode: Int, data: Intent?): String? {
        if (resultCode != Activity.RESULT_OK || data == null) return null
        val matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS) ?: return null
        return matches.firstOrNull { it.isNotBlank() }?.trim()
    }
}
