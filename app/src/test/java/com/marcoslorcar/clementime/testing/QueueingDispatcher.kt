package com.marcoslorcar.clementime.testing

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable

internal class QueueingDispatcher : CoroutineDispatcher() {
    private val queue = ArrayDeque<Runnable>()

    val pendingCount: Int
        get() = queue.size

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queue.addLast(block)
    }

    fun runPending() {
        while (queue.isNotEmpty()) {
            queue.removeFirst().run()
        }
    }

    fun runAllReversed() {
        val snapshot = queue.toList()
        queue.clear()
        snapshot.asReversed().forEach { it.run() }
    }
}
