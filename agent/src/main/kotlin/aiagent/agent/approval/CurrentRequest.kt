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
    private val chatId: String = requestKey,
) : ThreadContextElement<HeldRequest?>, AbstractCoroutineContextElement(Key) {
    override fun updateThreadContext(context: CoroutineContext): HeldRequest? {
        val previous = current.get()
        current.set(HeldRequest(requestKey, chatId))
        return previous
    }

    override fun restoreThreadContext(context: CoroutineContext, oldState: HeldRequest?) {
        if (oldState == null) current.remove() else current.set(oldState)
    }

    companion object Key : CoroutineContext.Key<CurrentRequest> {
        private val current = ThreadLocal<HeldRequest?>()

        fun key(): String? = current.get()?.requestKey?.trim()?.ifEmpty { null }

        fun chatId(): String? = current.get()?.chatId?.trim()?.ifEmpty { null }
    }
}

class HeldRequest(val requestKey: String, val chatId: String)
