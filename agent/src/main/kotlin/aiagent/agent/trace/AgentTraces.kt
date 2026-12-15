package aiagent.agent.trace

import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.trace.StatusCode
import io.opentelemetry.api.trace.Tracer
import io.opentelemetry.context.Scope
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk
import io.opentelemetry.sdk.trace.ReadableSpan
import io.opentelemetry.sdk.trace.SpanProcessor
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory

/**
 * Ślady modelu, narzędzia i decyzji. Domyślnie konsola, bez kolektora.
 * Atrybuty nie zawierają treści rozmowy ani argumentów narzędzia.
 */
object AgentTraces {
    @Volatile
    private var tracer: Tracer = OpenTelemetry.noop().getTracer("aiagent")

    private val log = LoggerFactory.getLogger(AgentTraces::class.java)

    fun install(env: (String) -> String?) {
        val exporter = env("OTEL_TRACES_EXPORTER")?.trim().orEmpty()
        val endpoint = env("OTEL_EXPORTER_OTLP_ENDPOINT")?.trim().orEmpty()
        val sdk = AutoConfiguredOpenTelemetrySdk.builder()
            .addPropertiesSupplier {
                if (exporter.isEmpty() && endpoint.isEmpty()) {
                    mapOf(
                        "otel.traces.exporter" to "console",
                        "otel.bsp.schedule.delay" to "200",
                    )
                } else {
                    emptyMap()
                }
            }
            .addTracerProviderCustomizer { builder, _ ->
                builder.addSpanProcessor(NameLoggingProcessor())
            }
            .build()
            .openTelemetrySdk
        tracer = sdk.getTracer("aiagent")
        log.info(
            if (exporter.equals("otlp", ignoreCase = true) || (exporter.isEmpty() && endpoint.isNotEmpty())) {
                "Ślady idą na otlp"
            } else {
                "Ślady idą na konsolę"
            },
        )
    }

    /** Test podmienia eksporter. Nie woła sieci. */
    fun installTracer(replacement: Tracer) {
        tracer = replacement
    }

    suspend fun <T> model(block: suspend () -> T): T = inSpan("model.call", emptyMap(), block)

    fun <T> tool(name: String, block: () -> T): T = inSpan("tool.call", mapOf("tool.name" to name), block)

    suspend fun <T> toolCall(name: String, block: suspend () -> T): T =
        inSpan("tool.call", mapOf("tool.name" to name), block)

    suspend fun <T> approval(approved: Boolean, block: suspend () -> T): T =
        inSpan("approval.decision", mapOf("decision" to if (approved) "approved" else "denied"), block)

    private fun <T> inSpan(name: String, attributes: Map<String, String>, block: () -> T): T {
        val span = tracer.spanBuilder(name).startSpan()
        attributes.forEach { (key, value) -> span.setAttribute(key, value) }
        val scope: Scope = span.makeCurrent()
        try {
            return block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            span.setStatus(StatusCode.ERROR)
            throw error
        } finally {
            scope.close()
            span.end()
        }
    }

    private suspend fun <T> inSpan(
        name: String,
        attributes: Map<String, String>,
        block: suspend () -> T,
    ): T {
        val span = tracer.spanBuilder(name).startSpan()
        attributes.forEach { (key, value) -> span.setAttribute(key, value) }
        val scope: Scope = span.makeCurrent()
        try {
            return block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            span.setStatus(StatusCode.ERROR)
            throw error
        } finally {
            scope.close()
            span.end()
        }
    }
}

/** Jedna linia z nazwą śladu. Bez atrybutów, żeby nie wypisać treści. */
private class NameLoggingProcessor : SpanProcessor {
    override fun onStart(parentContext: io.opentelemetry.context.Context, span: io.opentelemetry.sdk.trace.ReadWriteSpan) = Unit

    override fun isStartRequired(): Boolean = false

    override fun onEnd(span: ReadableSpan) {
        log.info("ślad {}", span.name)
    }

    override fun isEndRequired(): Boolean = true

    private companion object {
        private val log = LoggerFactory.getLogger(NameLoggingProcessor::class.java)
    }
}
