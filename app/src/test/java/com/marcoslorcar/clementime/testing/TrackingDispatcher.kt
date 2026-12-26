package com.marcoslorcar.clementime.testing

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.asCoroutineDispatcher

internal class TrackingDispatcher(private val delegate: CoroutineDispatcher) : CoroutineDispatcher() {
    val dispatchCount = AtomicInteger(0)
    val executedThreadNames = CopyOnWriteArrayList<String>()

    override fun isDispatchNeeded(context: CoroutineContext): Boolean = true

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        dispatchCount.incrementAndGet()
        delegate.dispatch(context) {
            executedThreadNames.add(Thread.currentThread().name)
            block.run()
        }
    }
}

internal fun newNamedSingleThreadDispatcher(name: String): ExecutorCoroutineDispatcher =
    Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, name).apply { isDaemon = true }
        }
        .asCoroutineDispatcher()
