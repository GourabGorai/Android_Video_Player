package com.example.myapplication

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Intercepts raw PCM audio bytes from ExoPlayer for translation.
 * Phase 2: On-Device Audio Extraction.
 */
@OptIn(UnstableApi::class)
class SubtitleAudioProcessor(
    private val onBufferFull: (ByteArray, Int, Int) -> Unit // data, sampleRate, channelCount
) : AudioProcessor {

    private var inputAudioFormat = AudioFormat.NOT_SET
    private var outputBuffer = AudioProcessor.EMPTY_BUFFER
    private var inputEnded = false

    private var currentChunk: ByteBuffer? = null

    override fun configure(inputAudioFormat: AudioFormat): AudioFormat {
        Log.d("SubtitleAudioProcessor", "configure: $inputAudioFormat")
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        this.inputAudioFormat = inputAudioFormat
        
        // Approx 2 seconds of audio buffer
        val bufferSize = inputAudioFormat.sampleRate * inputAudioFormat.channelCount * 2 * 2
        currentChunk = ByteBuffer.allocate(bufferSize)
        
        return inputAudioFormat
    }

    override fun isActive(): Boolean {
        return inputAudioFormat != AudioFormat.NOT_SET
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        Log.v("SubtitleAudioProcessor", "queueInput: $remaining bytes")

        // 1. Prepare output buffer (for playback)
        if (outputBuffer.capacity() < remaining) {
            outputBuffer = ByteBuffer.allocateDirect(remaining).order(ByteOrder.nativeOrder())
        } else {
            outputBuffer.clear()
        }
        
        // 2. Copy data for processing and consume inputBuffer
        val data = ByteArray(remaining)
        inputBuffer.get(data) // This moves the inputBuffer position to its limit
        
        // 3. Fill output buffer for pass-through (so audio is audible)
        outputBuffer.put(data)
        outputBuffer.flip()

        // 4. Fill our subtitle buffer
        val chunk = currentChunk ?: return
        var offset = 0
        while (offset < remaining) {
            val toCopy = minOf(remaining - offset, chunk.remaining())
            chunk.put(data, offset, toCopy)
            offset += toCopy

            if (!chunk.hasRemaining()) {
                val fullData = chunk.array().copyOf()
                Log.d("SubtitleAudioProcessor", "Buffer full, calling onBufferFull with ${fullData.size} bytes")
                onBufferFull(fullData, inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
                chunk.clear()
            }
        }
    }

    override fun queueEndOfStream() {
        inputEnded = true
        currentChunk?.let { chunk ->
            if (chunk.position() > 0) {
                val data = chunk.array().copyOfRange(0, chunk.position())
                onBufferFull(data, inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
                chunk.clear()
            }
        }
    }

    override fun getOutput(): ByteBuffer {
        val buffer = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return buffer
    }

    override fun isEnded(): Boolean {
        return inputEnded && outputBuffer === AudioProcessor.EMPTY_BUFFER
    }

    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        inputEnded = false
        currentChunk?.clear()
    }

    override fun reset() {
        flush()
        inputAudioFormat = AudioFormat.NOT_SET
        currentChunk = null
    }
}
