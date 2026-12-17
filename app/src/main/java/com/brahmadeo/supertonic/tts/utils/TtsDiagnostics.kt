package com.brahmadeo.supertonic.tts.utils

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * Records what the system TTS engine was asked to say and what it produced. Debug builds only.
 *
 * Files stay on the device, in Android/data/<package>/files/tts_diag:
 *  - log.jsonl: one JSON object per synthesized line
 *  - <id>_1x.wav: audio as the model produced it
 *  - <id>_out.wav: audio as sent to the reader app, after the speed change
 */
class TtsDiagnostics(private val context: Context) {
    private val enabled = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private val dir: File? by lazy {
        if (!enabled) null
        else context.getExternalFilesDir("tts_diag")?.also { it.mkdirs() }
    }

    fun record(
        id: String,
        fields: Map<String, Any?>,
        modelAudio: ByteArray?,
        outputAudio: ByteArray?,
        sampleRate: Int
    ) {
        val target = dir ?: return
        // Diagnostics must never be able to break speech.
        try {
            val json = JSONObject()
            json.put("id", id)
            fields.forEach { (key, value) -> json.put(key, value ?: JSONObject.NULL) }
            File(target, "log.jsonl").appendText(json.toString() + "\n")
            Log.i(TAG, json.toString())
            if (modelAudio != null) WavUtils.saveWav(File(target, "${id}_1x.wav"), modelAudio, sampleRate)
            if (outputAudio != null) WavUtils.saveWav(File(target, "${id}_out.wav"), outputAudio, sampleRate)
            trim(target)
        } catch (e: Exception) {
            Log.w(TAG, "Could not write diagnostics", e)
        }
    }

    private fun trim(target: File) {
        val wavs = target.listFiles { _, name -> name.endsWith(".wav") } ?: return
        if (wavs.size <= MAX_WAVS) return
        wavs.sortedBy { it.name }.take(wavs.size - MAX_WAVS).forEach { it.delete() }
    }

    private companion object {
        const val TAG = "SupertonicDiag"
        const val MAX_WAVS = 400
    }
}
