// SPDX-License-Identifier: AGPL-3.0-or-later

package com.tworabbitssoftware.foldmark.core.session

import java.util.concurrent.ConcurrentHashMap

/**
 * The process-level holder of document sessions, keyed per window (technical-approach section 6).
 *
 * One instance lives in the app process (the Application owns it). An Activity that is rebuilt asks for its window's
 * session again and finds the same object, with its place, its open document and its password.
 */
class DocumentSessions {
    private val sessions = ConcurrentHashMap<String, DocumentSession>()
    private val recent = ArrayDeque<DocumentSession>()

    /** Returns the session of [windowKey], creating it with [create] only if there is none. */
    fun getOrCreate(windowKey: String, create: () -> DocumentSession): DocumentSession =
        sessions.computeIfAbsent(windowKey) { create().also { remember(it) } }

    private fun remember(session: DocumentSession) {
        synchronized(recent) {
            recent.addLast(session)
            while (recent.size > RECENT_LIMIT) recent.removeFirst()
        }
    }

    /**
     * The sessions this holder created most recently (the last [RECENT_LIMIT]), including the ones that were released. For tests and diagnostics:
     * a session that was released but not closed is a leak in the engine, and this is how a test finds it.
     */
    val recentSessions: List<DocumentSession> get() = synchronized(recent) { recent.toList() }

    fun peek(windowKey: String): DocumentSession? = sessions[windowKey]

    /** Forgets the session of [windowKey]. The caller closes it first. */
    fun release(windowKey: String): DocumentSession? = sessions.remove(windowKey)

    val windowKeys: Set<String> get() = sessions.keys.toSet()

    private companion object {
        const val RECENT_LIMIT = 64
    }
}
