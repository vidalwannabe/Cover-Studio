package com.vidal.coverstudio.util

import java.util.concurrent.ThreadFactory

/** Names a pool's threads and makes them daemons, so they never keep the process alive. */
fun daemonThreads(name: String) = ThreadFactory { r -> Thread(r, name).apply { isDaemon = true } }
