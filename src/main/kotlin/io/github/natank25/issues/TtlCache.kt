package io.github.natank25.issues

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration

/** A small in-memory cache whose entries expire after [ttl]. Concurrent loads of one key run only once. */
class TtlCache<K : Any, V>(private val ttl: Duration, private val nowMillis: () -> Long = System::currentTimeMillis) {
    private class Entry<V>(val value: V, val loadedAt: Long)

    private val mutex = Mutex()
    private val entries = HashMap<K, Entry<V>>()

    suspend fun getOrLoad(key: K, load: suspend () -> V): V = mutex.withLock {
        val now = nowMillis()
        entries[key]?.takeIf { now - it.loadedAt < ttl.inWholeMilliseconds }?.let { return it.value }
        load().also { entries[key] = Entry(it, now) }
    }

    suspend fun invalidate(key: K) {
        mutex.withLock { entries.remove(key) }
    }
}
