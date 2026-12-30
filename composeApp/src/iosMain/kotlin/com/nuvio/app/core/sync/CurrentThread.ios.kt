package com.nuvio.app.core.sync

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toLong
import platform.posix.pthread_self

@OptIn(ExperimentalForeignApi::class)
internal actual fun currentThreadId(): Long = pthread_self().toLong()
