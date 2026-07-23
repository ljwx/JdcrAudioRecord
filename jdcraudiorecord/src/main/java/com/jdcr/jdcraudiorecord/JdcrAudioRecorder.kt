package com.jdcr.jdcraudiorecord

import android.Manifest
import androidx.annotation.RequiresPermission
import com.jdcr.jdcraudiorecord.config.JdcrAudioRecordConfig
import com.jdcr.jdcraudiorecord.core.JdcrRecordingSession
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcraudiorecord.state.JdcrRecordStartResult
import com.jdcr.jdcraudiorecord.state.JdcrRecordingState
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog
import com.jdcr.jdcrbase.coroutine.JdcrSafeCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 可重复使用的录音器。一次录音结束后可以再次调用 [start]，每次都会创建独立的录音会话。
 * 调用 [destroy] 后录音器才会永久不可用。
 *
 * [start] 返回 [JdcrRecordStartResult.Accept] 仅表示任务已受理，真正启动结果通过 [state]
 * 中的 [JdcrRecordingState.Recording] 或 [JdcrRecordingState.Failed] 通知。
 * 当 Sink 持续消费过慢并占满采集队列时，会终止本次录音并进入 Failed，避免静默丢失 PCM。
 */
class JdcrAudioRecorder @JvmOverloads constructor(
    private val config: JdcrAudioRecordConfig = JdcrAudioRecordConfig(),
    sinks: List<JdcrAudioSink> = emptyList(),
) {

    private val lock = Any()
    private val sinks = sinks.toList()
    private val coroutine = JdcrSafeCoroutineScope(Dispatchers.IO, "JdcrAudioRecorder") { error ->
        JdcrAudioRecordLog.e("录音协程发生未处理异常", error)
    }

    private val mutableState = MutableStateFlow<JdcrRecordingState>(JdcrRecordingState.Idle)

    /** 进入 Stopped、Failed 或 Destroyed 时，本次会话资源已经完成清理。 */
    val state: StateFlow<JdcrRecordingState> = mutableState.asStateFlow()

    private var destroyed = false
    private var activeSession: JdcrRecordingSession? = null
    private var recordingJob: Job? = null

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun start(): JdcrRecordStartResult = synchronized(lock) {
        JdcrAudioRecordLog.i("触发开始录音,起点")
        when {
            destroyed -> JdcrRecordStartResult.Rejected
            recordingJob != null -> JdcrRecordStartResult.Already

            else -> {
                val session = JdcrRecordingSession(config, sinks)
                activeSession = session
                mutableState.value = JdcrRecordingState.Starting
                val job = coroutine.launch { startRecordingTask(session) }
                recordingJob = job
                job.invokeOnCompletion {
                    synchronized(lock) {
                        if (recordingJob === job) {
                            recordingJob = null
                            activeSession = null
                            if (destroyed) {
                                JdcrAudioRecordLog.i("录音器释放流程已结束")
                                mutableState.value = JdcrRecordingState.Destroyed
                            }
                        }
                    }
                }
                JdcrRecordStartResult.Accept
            }
        }
    }

    /**
     * 暂停向 Sink 输出 PCM。底层 AudioRecord 和采集协程不会停止。
     * 已经进入某个 Sink 的一个数据包可能正常执行完，队列中尚未消费的数据包会立即失效。
     */
    fun pause(): Boolean = synchronized(lock) {
        val current = mutableState.value
        if (current !is JdcrRecordingState.Recording) {
            JdcrAudioRecordLog.w("非录音中,不执行暂停")
            return@synchronized false
        }
        val session = activeSession ?: return@synchronized false
        session.pauseOutput()
        mutableState.value = JdcrRecordingState.Paused(current.info)
        JdcrAudioRecordLog.i("已暂停投递新的PCM数据包，AudioRecord继续运行")
        true
    }

    /** 恢复向 Sink 输出 PCM。 */
    fun resume(): Boolean = synchronized(lock) {
        val current = mutableState.value
        if (current !is JdcrRecordingState.Paused) {
            JdcrAudioRecordLog.w("非暂停中,无法恢复")
            return@synchronized false
        }
        val session = activeSession ?: return@synchronized false
        session.resumeOutput()
        mutableState.value = JdcrRecordingState.Recording(current.info)
        JdcrAudioRecordLog.i("已恢复投递PCM数据包")
        true
    }

    /**
     * 请求正常停止录音。方法返回时状态可能仍为 Stopping，终态表示完整收尾已经结束。
     * 为了可靠打断阻塞读取，调用过程中会直接执行系统 AudioRecord.stop()。
     */
    fun stop() {
        requestStop()
    }

    /** 请求正常停止，并等待本次录音及 Sink 完成收尾。 */
    suspend fun stopAndAwait() {
        requestStop()?.join()
    }

    private fun requestStop(): Job? {
        JdcrAudioRecordLog.i("触发停止录音")
        val (session, job) = synchronized(lock) {
            val currentJob = recordingJob ?: return@synchronized null to null
            val sessionToStop = when (mutableState.value) {
                JdcrRecordingState.Starting,
                is JdcrRecordingState.Recording,
                is JdcrRecordingState.Paused -> {
                    mutableState.value = JdcrRecordingState.Stopping
                    activeSession
                }

                else -> null
            }
            sessionToStop to currentJob
        }
        if (session != null) {
            JdcrAudioRecordLog.i("收到停止录音请求，执行结束录音会话并清理资源")
            session.requestStop()
        }
        return job
    }

    /**
     * 请求取消当前任务并销毁录音器。该方法不会等待异步资源收尾完成；需要等待时使用
     * [destroyAndAwait]。
     */
    fun destroy() {
        JdcrAudioRecordLog.i("触发销毁录音资源")
        val session = synchronized(lock) {
            if (destroyed) {
                JdcrAudioRecordLog.i("已经销毁,不处理")
                return
            }
            destroyed = true
            val job = recordingJob
            if (job?.isCompleted == false) {
                JdcrAudioRecordLog.i("录音器有任务，正在结束录音会话并清理资源")
                mutableState.value = JdcrRecordingState.Stopping
            } else {
                JdcrAudioRecordLog.i("录音器当前没任务")
                mutableState.value = JdcrRecordingState.Destroyed
            }
            activeSession
        }
        session?.requestStop()
        coroutine.destroy()
    }

    /** 请求销毁并等待录音任务和相关资源完成收尾。 */
    suspend fun destroyAndAwait() {
        destroy()
        val job = synchronized(lock) { recordingJob }
        job?.join()
    }

    private suspend fun startRecordingTask(session: JdcrRecordingSession) {
        val terminalState = try {
            session.run { info ->
                synchronized(lock) {
                    if (mutableState.value === JdcrRecordingState.Starting) {
                        JdcrAudioRecordLog.i("录音内部流程完成,启动成功")
                        mutableState.value = JdcrRecordingState.Recording(info)
                    }
                }
            }
            JdcrRecordingState.Stopped
        } catch (error: CancellationException) {
            val scopeWasCancelled = !currentCoroutineContext().isActive
            if (scopeWasCancelled) {
                JdcrAudioRecordLog.i("录音任务已取消，资源清理流程已结束")
                JdcrRecordingState.Stopped
            } else {
                JdcrAudioRecordLog.e("录音会话意外取消", error)
                JdcrRecordingState.Failed(error)
            }
        } catch (error: Throwable) {
            JdcrAudioRecordLog.e("录音会话执行异常", error)
            JdcrRecordingState.Failed(error)
        }

        synchronized(lock) {
            activeSession = null
            recordingJob = null
            if (destroyed) {
                JdcrAudioRecordLog.i("录音器释放流程已结束")
                mutableState.value = JdcrRecordingState.Destroyed
            } else {
                mutableState.value = terminalState
                if (terminalState === JdcrRecordingState.Stopped) {
                    JdcrAudioRecordLog.i("录音正常停止，状态已更新为Stopped")
                }
            }
        }
    }

}
