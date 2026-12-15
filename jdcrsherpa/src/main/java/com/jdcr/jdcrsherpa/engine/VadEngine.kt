package com.jdcr.jdcrsherpa.engine

import android.content.Context
import com.jdcr.jdcrsherpa.SherpaEvent
import com.jdcr.jdcrsherpa.config.SherpaVadModel
import com.jdcr.jdcrsherpa.config.VadEngineConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.TenVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlin.math.min

internal class VadEngine(
    context: Context,
    sampleRate: Int,
    config: VadEngineConfig,
) {

    private var vad: Vad?
    private val probeSize: Int = config.model.windowSizeSamples
    private var speechDetected = false

    val isSpeechDetected: Boolean
        get() = speechDetected

    init {
        val source = ResolvedModelSource(context, config.source)
        val nativeConfig = VadModelConfig().apply {
            this.sampleRate = sampleRate
            numThreads = config.numThreads
            provider = config.provider
            debug = config.debug

            when (val model = config.model) {
                is SherpaVadModel.Silero -> {
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = source.path(model.path),
                        threshold = model.threshold,
                        minSilenceDuration = model.minSilenceDurationSeconds,
                        minSpeechDuration = model.minSpeechDurationSeconds,
                        windowSize = model.windowSizeSamples,
                        maxSpeechDuration = model.maxSpeechDurationSeconds,
                    )
                }

                is SherpaVadModel.Ten -> {
                    tenVadModelConfig = TenVadModelConfig(
                        model = source.path(model.path),
                        threshold = model.threshold,
                        minSilenceDuration = model.minSilenceDurationSeconds,
                        minSpeechDuration = model.minSpeechDurationSeconds,
                        windowSize = model.windowSizeSamples,
                        maxSpeechDuration = model.maxSpeechDurationSeconds,
                    )
                }
            }
        }
        vad = Vad(
            assetManager = source.assetManager,
            config = nativeConfig,
        )
    }

    fun acceptWaveform(samples: FloatArray): List<SherpaEvent> {
        val current = vad ?: return emptyList()
        val events = mutableListOf<SherpaEvent>()
        var offset = 0
        while (offset < samples.size) {
            val end = min(offset + probeSize, samples.size)
            val chunk = if (offset == 0 && end == samples.size) {
                samples
            } else {
                samples.copyOfRange(offset, end)
            }
            current.acceptWaveform(chunk)
            collectTransition(current, events)
            drainCompletedSegments(current)
            offset = end
        }
        return events
    }

    fun finishInput(): List<SherpaEvent> {
        val current = vad ?: return emptyList()
        current.flush()
        val events = mutableListOf<SherpaEvent>()
        collectTransition(current, events)
        if (speechDetected) {
            speechDetected = false
            events += SherpaEvent.SpeechEnded
        }
        drainCompletedSegments(current)
        current.reset()
        return events
    }

    fun reset() {
        vad?.reset()
        speechDetected = false
    }

    fun release() {
        vad?.release()
        vad = null
        speechDetected = false
    }

    private fun collectTransition(current: Vad, events: MutableList<SherpaEvent>) {
        val currentlyDetected = current.isSpeechDetected()
        if (currentlyDetected == speechDetected) return

        speechDetected = currentlyDetected
        events += if (currentlyDetected) {
            SherpaEvent.SpeechStarted
        } else {
            SherpaEvent.SpeechEnded
        }
    }

    private fun drainCompletedSegments(current: Vad) {
        while (!current.empty()) {
            current.pop()
        }
    }
}
