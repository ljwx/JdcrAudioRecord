package com.jdcr.jdcraudiorecord

import android.Manifest
import androidx.annotation.RequiresPermission
import com.jdcr.jdcraudiorecord.config.JdcrAudioRecordConfig
import com.jdcr.jdcraudiorecord.core.JdcrRecordingSession
import com.jdcr.jdcraudiorecord.sink.JdcrAudioSink
import com.jdcr.jdcraudiorecord.state.JdcrRecordStartOutcome
import com.jdcr.jdcraudiorecord.state.JdcrRecordStartResult
import com.jdcr.jdcraudiorecord.state.JdcrRecordingState
import com.jdcr.jdcraudiorecord.util.JdcrAudioRecordLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
 * [start] 用于非阻塞提交启动请求；需要判断本次启动是否成功时使用 [startAndAwait]。
 * [state] 用于持续观察录音生命周期及启动后的运行期故障。
 * 当 Sink 持续消费过慢并占满采集队列时，会终止本次录音并进入 Failed，避免静默丢失 PCM。
 */
class JdcrAudioRecorder @JvmOverloads constructor(
    private val config: JdcrAudioRecordConfig = JdcrAudioRecordConfig(),
    sinks: List<JdcrAudioSink> = emptyList(),
) {

    private val lock = Any()
    private val sinks = sinks.toList()
    private val coroutine = CoroutineScope(
        SupervisorJob() +
            Dispatchers.IO +
            CoroutineName("JdcrAudioRecorder"),
    )

    private val mutableState = MutableStateFlow<JdcrRecordingState>(JdcrRecordingState.Idle)

    /** 进入 Stopped、Failed 或 Destroyed 时，本次会话资源已经完成清理。 */
    val state: StateFlow<JdcrRecordingState> = mutableState.asStateFlow()

    private var destroyed = false
    private var activeSession: JdcrRecordingSession? = null
    private var recordingJob: Job? = null

    /** 非阻塞提交启动请求，返回值仅表示请求是否被录音器受理。 */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun start(): JdcrRecordStartResult = when (requestStart()) {
        is StartRequest.Accepted -> JdcrRecordStartResult.Accept
        StartRequest.Already -> JdcrRecordStartResult.Already
        StartRequest.Rejected -> JdcrRecordStartResult.Rejected
    }

    /**
     * 提交启动请求并等待启动阶段结束，不会阻塞调用线程。
     *
     * [JdcrRecordStartOutcome.Started] 表示 AudioRecord 和所有 Sink 均已完成启动；后续运行期
     * 故障仍通过 [state] 通知。调用方协程取消只会结束等待，不会停止已经提交的录音任务；
     * 需要终止录音时应显式调用 [stop] 或 [destroy]。
     */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    suspend fun startAndAwait(): JdcrRecordStartOutcome = when (val request = requestStart()) {
        is StartRequest.Accepted -> request.outcome.await()
        StartRequest.Already -> JdcrRecordStartOutcome.Already
        StartRequest.Rejected -> JdcrRecordStartOutcome.Rejected
    }

    private fun requestStart(): StartRequest = synchronized(lock) {
        JdcrAudioRecordLog.i("触发开始录音,起点")
        when {
            destroyed -> StartRequest.Rejected
            recordingJob != null -> StartRequest.Already

            else -> {
                val startOutcome = CompletableDeferred<JdcrRecordStartOutcome>()
                val session = JdcrRecordingSession(config, sinks)
                activeSession = session
                mutableState.value = JdcrRecordingState.Starting
                val job = coroutine.launch { startRecordingTask(session, startOutcome) }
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
                    startOutcome.complete(JdcrRecordStartOutcome.Aborted)
                }
                StartRequest.Accepted(startOutcome)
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
        session?.requestStop()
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
                mutableState.value = JdcrRecordingState.Stopping
            } else {
                mutableState.value = JdcrRecordingState.Destroyed
            }
            activeSession
        }
        session?.requestStop()
        coroutine.cancel()
    }

    /** 请求销毁并等待录音任务和相关资源完成收尾。 */
    suspend fun destroyAndAwait() {
        destroy()
        val job = synchronized(lock) { recordingJob }
        job?.join()
    }

    private suspend fun startRecordingTask(
        session: JdcrRecordingSession,
        startOutcome: CompletableDeferred<JdcrRecordStartOutcome>,
    ) {
        val terminalState = try {
            session.run { info ->
                val started = synchronized(lock) {
                    if (mutableState.value === JdcrRecordingState.Starting) {
                        JdcrAudioRecordLog.i("录音已启动")
                        mutableState.value = JdcrRecordingState.Recording(info)
                        true
                    } else {
                        false
                    }
                }
                if (started) {
                    startOutcome.complete(JdcrRecordStartOutcome.Started(info))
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
                    JdcrAudioRecordLog.i("录音已停止")
                }
            }
        }

        val unresolvedStartOutcome = when (terminalState) {
            is JdcrRecordingState.Failed ->
                JdcrRecordStartOutcome.Failed(terminalState.cause)

            else -> JdcrRecordStartOutcome.Aborted
        }
        startOutcome.complete(unresolvedStartOutcome)
    }

    private sealed interface StartRequest {
        data class Accepted(
            val outcome: CompletableDeferred<JdcrRecordStartOutcome>,
        ) : StartRequest

        object Already : StartRequest

        object Rejected : StartRequest
    }
}
