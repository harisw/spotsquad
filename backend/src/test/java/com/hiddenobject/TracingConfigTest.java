package com.hiddenobject;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TracingConfigTest {
    private final Tracer tracer = SdkTracerProvider.builder()
            .setSampler(new TracingConfig().sampler(0.0)) // keeps nothing by chance
            .build().get("test");

    @Test
    void aCurationSpanIsKeptEvenInsideARequestThatIsNot() {
        Span request = tracer.spanBuilder("http post").startSpan();
        Span run = tracer.spanBuilder("curation start run").setParent(Context.root().with(request)).startSpan();
        Span call = tracer.spanBuilder("grpc call").setParent(Context.root().with(run)).startSpan();

        assertThat(request.getSpanContext().isSampled()).isFalse();
        assertThat(run.getSpanContext().isSampled()).isTrue();
        assertThat(call.getSpanContext().isSampled()).isTrue(); // so the pipeline keeps its part too
    }
}
