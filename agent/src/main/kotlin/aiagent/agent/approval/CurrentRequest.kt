package aiagent.agent.approval

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.ThreadContextElement

/**
 * Jedno żądanie użytkownika. Kolejne zawieszenia wracają na ten sam wątek,
 * więc pobranie i polecenie widzą ten sam klucz.
 */
class CurrentRequest(
    private val requestKey: String,
) : ThreadContextElement<String?>, AbstractCoroutineContextElement(Key) {
    override fun updateThreadContext(context: CoroutineContext): String? {
        val previous = current.get()
        current.set(requestKey)
        return previous
    }

    override fun restoreThreadContext(context: CoroutineContext, oldState: String?) {
        if (oldState == null) current.remove() else current.set(oldState)
    }

    companion object Key : CoroutineContext.Key<CurrentRequest> {
        private val current = ThreadLocal<String?>()

        fun key(): String? = current.get()?.trim()?.ifEmpty { null }
    }
}
