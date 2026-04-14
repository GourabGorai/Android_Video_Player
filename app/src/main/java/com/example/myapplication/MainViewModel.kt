package com.example.myapplication

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Retrofit
import java.io.File
import java.io.FileOutputStream
import org.json.JSONObject

class MainViewModel : ViewModel() {

    private val _subtitleText = MutableStateFlow("Subtitles will appear here...")
    val subtitleText: StateFlow<String> = _subtitleText

    private val _statusText = MutableStateFlow("Status: Ready")
    val statusText: StateFlow<String> = _statusText

    private var currentTranslationJob: Job? = null
    private var subtitleTimerJob: Job? = null

    private val apiSecret = "NRUF7TMLIOIMEWAOOILUYT3VHTFG4COU"

    private val retrofit = Retrofit.Builder()
        .baseUrl("https://api.wit.ai/")
        .build()

    private val whisperService = retrofit.create(WhisperService::class.java)

    private val tamilToEnglishTranslator: Translator

    init {
        val options = TranslatorOptions.Builder()
            .setSourceLanguage(TranslateLanguage.TAMIL)
            .setTargetLanguage(TranslateLanguage.ENGLISH)
            .build()
        tamilToEnglishTranslator = Translation.getClient(options)

        // Download translation model if needed
        _statusText.value = "Status: Downloading translation model..."
        val conditions = DownloadConditions.Builder()
            .requireWifi()
            .build()
        tamilToEnglishTranslator.downloadModelIfNeeded(conditions)
            .addOnSuccessListener { 
                _statusText.value = "Status: Model ready"
                Log.d("MainViewModel", "Translation model downloaded successfully")
            }
            .addOnFailureListener { e -> 
                _subtitleText.value = "Translation model error: ${e.message}"
                _statusText.value = "Status: Model download failed"
                Log.e("MainViewModel", "Model download failed", e)
            }
    }

    fun processAudioChunk(audioData: ByteArray, sampleRate: Int, channelCount: Int, cacheDir: File) {
        Log.d("MainViewModel", "Processing audio chunk: ${audioData.size} bytes")
        _statusText.value = "Status: Processing audio..."
        currentTranslationJob?.cancel()
        currentTranslationJob = viewModelScope.launch {
            var tempFile: File? = null
            var wavFile: File? = null
            try {
                tempFile = File(cacheDir, "chunk_${System.currentTimeMillis()}.pcm")
                FileOutputStream(tempFile).use { it.write(audioData) }

                wavFile = addWavHeader(tempFile, audioData.size, sampleRate, channelCount)

                val requestFile = wavFile.readBytes().toRequestBody("audio/wav".toMediaType())

                Log.d("MainViewModel", "Calling Wit.ai API...")
                _statusText.value = "Status: Transcribing..."
                val responseBody = whisperService.translateAudio(
                    auth = "Bearer $apiSecret",
                    audio = requestFile
                )

                val responseText = responseBody.string()
                Log.d("MainViewModel", "Wit.ai response length: ${responseText.length}")
                
                if (responseText.isBlank()) {
                    Log.d("MainViewModel", "Empty response from Wit.ai")
                    _statusText.value = "Status: Empty response"
                    return@launch
                }

                // Wit.ai returns a stream of JSON objects. They might be separated by newlines or just concatenated.
                // We want the text from the FINAL_TRANSCRIPTION or the last PARTIAL_TRANSCRIPTION.
                
                var transcribedTamil = ""
                
                // Try to find the last "text" value in the entire response
                // Regex to find: "text": "..."
                val regex = Regex("\"text\"\\s*:\\s*\"([^\"]+)\"")
                val matches = regex.findAll(responseText).toList()
                
                if (matches.isNotEmpty()) {
                    // Get the last match's first group (the text content)
                    transcribedTamil = matches.last().groupValues[1]
                }

                if (transcribedTamil.isNotEmpty()) {
                    Log.d("MainViewModel", "Transcribed Tamil: $transcribedTamil")
                    _statusText.value = "Status: Translating..."
                    // Translate Tamil to English using ML Kit
                    tamilToEnglishTranslator.translate(transcribedTamil)
                        .addOnSuccessListener { translatedText ->
                            Log.d("MainViewModel", "Translated English: $translatedText")
                            _subtitleText.value = translatedText
                            _statusText.value = "Status: Done"
                            
                            subtitleTimerJob?.cancel()
                            subtitleTimerJob = launch {
                                delay(3000)
                                _subtitleText.value = ""
                            }
                        }
                        .addOnFailureListener { e ->
                            Log.e("MainViewModel", "Translation failed", e)
                            _subtitleText.value = "Translation failed: ${e.message}"
                            _statusText.value = "Status: Translation Error"
                        }
                } else {
                    Log.d("MainViewModel", "No speech detected in chunk")
                    _statusText.value = "Status: No speech detected"
                    subtitleTimerJob?.cancel()
                    subtitleTimerJob = launch {
                        delay(2000)
                        if (_statusText.value == "Status: No speech detected") {
                            _subtitleText.value = ""
                        }
                    }
                }

            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    Log.e("MainViewModel", "Error in processAudioChunk", e)
                    _subtitleText.value = "Error: ${e.message}"
                    _statusText.value = "Status: Error"
                }
            } finally {
                tempFile?.delete()
                wavFile?.delete()
            }
        }
    }

    private fun addWavHeader(pcmFile: File, pcmDataSize: Int, sampleRate: Int, channelCount: Int): File {
        val wavFile = File(pcmFile.absolutePath.replace(".pcm", ".wav"))
        val totalDataLen = pcmDataSize + 36
        val bitrate = sampleRate * 16 * channelCount / 8

        FileOutputStream(wavFile).use { out ->
            out.write("RIFF".toByteArray())
            out.write(intToByteArray(totalDataLen))
            out.write("WAVE".toByteArray())
            out.write("fmt ".toByteArray())
            out.write(intToByteArray(16)) 
            out.write(shortToByteArray(1)) 
            out.write(shortToByteArray(channelCount.toShort()))
            out.write(intToByteArray(sampleRate))
            out.write(intToByteArray(bitrate))
            out.write(shortToByteArray((channelCount * 2).toShort())) 
            out.write(shortToByteArray(16)) 
            out.write("data".toByteArray())
            out.write(intToByteArray(pcmDataSize))
            out.write(pcmFile.readBytes())
        }
        return wavFile
    }

    private fun intToByteArray(value: Int): ByteArray {
        return byteArrayOf(
            value.toByte(),
            (value ushr 8).toByte(),
            (value ushr 16).toByte(),
            (value ushr 24).toByte()
        )
    }

    private fun shortToByteArray(value: Short): ByteArray {
        return byteArrayOf(
            value.toByte(),
            (value.toInt() ushr 8).toByte()
        )
    }

    fun cancelAllRequests() {
        currentTranslationJob?.cancel()
        subtitleTimerJob?.cancel()
        _subtitleText.value = ""
    }

    override fun onCleared() {
        super.onCleared()
        tamilToEnglishTranslator.close()
        cancelAllRequests()
    }
}
