package com.ryderdavid.voicebar

import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * voicebar-495c: one worker thread, in order. Once shut down (the keyboard service is destroyed), work handed to
 * it is dropped quietly instead of throwing, so the service can shut down every worker it made: each recreated
 * service otherwise left its threads (and what they held) behind for the life of the process.
 */
fun singleWorker(name: String): ExecutorService = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue(),
    { r -> Thread(r, name).apply { isDaemon = true } }, ThreadPoolExecutor.DiscardPolicy())
