package com.hiddenobject;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelCurrentTraceContext;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Through Micrometer, as the application does it: the sampler only sees what Micrometer passes on at the start. */
class TracingConfigTest {
    private final Tracer tracer = new OtelTracer(
            SdkTracerProvider.builder()
                    .setSampler(new TracingConfig().sampler(0.0)) // keeps nothing by chance
                    .build().get("test"),
            new OtelCurrentTraceContext(), event -> { });

    @Test
    void aCurationSpanIsKeptEvenInsideARequestThatIsNot() {
        Span request = tracer.nextSpan().start();
        Span run = tracer.spanBuilder().name("curation start run").setParent(request.context()).start();
        Span call = tracer.nextSpan(run).start();

        assertThat(request.context().sampled()).isFalse();
        assertThat(run.context().sampled()).isTrue();
        assertThat(call.context().sampled()).isTrue(); // so the pipeline keeps its part too
    }
}
