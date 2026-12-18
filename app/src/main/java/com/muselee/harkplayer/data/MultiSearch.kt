package com.muselee.harkplayer.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

/** One site's answer to a multi-site search: its items, or why it failed. */
data class SiteResult(val site: Site, val videos: List<Vod>, val error: String? = null)

/**
 * Searches many sites at once (FongMi-style 全网搜索): at most [concurrency] sites in flight, each given
 * [timeoutMs]; every site's answer is emitted as soon as it arrives, a slow or broken site only fails itself.
 */
class MultiSearch(private val concurrency: Int = 5, private val timeoutMs: Long = 15_000) {

    fun run(sites: List<Site>, keyword: String, search: suspend (Site, String) -> VodPage): Flow<SiteResult> = channelFlow {
        val gate = Semaphore(concurrency.coerceAtLeast(1))
        sites.forEach { site ->
            launch {
                val r = gate.withPermit {
                    try {
                        SiteResult(site, withTimeout(timeoutMs) { search(site, keyword) }.videos)
                    } catch (e: TimeoutCancellationException) {
                        SiteResult(site, emptyList(), "超时")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        SiteResult(site, emptyList(), e.message ?: e.toString())
                    }
                }
                send(r)
            }
        }
    }

    companion object {
        /** Sites worth asking: supported and marked searchable in the config. */
        fun searchable(sites: List<Site>): List<Site> = sites.filter { it.supported && it.searchable }

        /** 换源: does a result [name] look like the same title as [title]? Ignores spaces, punctuation and case. */
        fun sameTitle(title: String, name: String): Boolean {
            val a = norm(title); val b = norm(name)
            return a.isNotEmpty() && b.isNotEmpty() && (a == b || b.startsWith(a) || a.startsWith(b))
        }

        private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
    }
}
