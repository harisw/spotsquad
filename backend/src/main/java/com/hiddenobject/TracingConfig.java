package com.hiddenobject;

import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.context.Context;
import io.opentelemetry.sdk.trace.data.LinkData;
import io.opentelemetry.sdk.trace.samplers.Sampler;
import io.opentelemetry.sdk.trace.samplers.SamplingResult;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/** Which traces are kept. Player traffic is sampled; a curation run is rare, and the one you'll want to debug. */
@Configuration(proxyBeanMethods = false)
class TracingConfig {
    private static final String ALWAYS_KEPT = "curation ";

    @Bean
    Sampler sampler(@Value("${management.tracing.sampling.probability}") double probability) {
        return new KeepCuration(Sampler.parentBased(Sampler.traceIdRatioBased(probability)));
    }

    /**
     * Goes by the span's name, because Micrometer adds the attributes only when a span ends. An
     * Observation's name comes just as late, so start such a span with a Tracer. It ignores the
     * parent on purpose: a run started from a page request that isn't kept is still kept, pipeline included.
     */
    record KeepCuration(Sampler others) implements Sampler {
        @Override
        public SamplingResult shouldSample(Context parent, String traceId, String name, SpanKind kind,
                                           Attributes attributes, List<LinkData> links) {
            if (name.startsWith(ALWAYS_KEPT)) return SamplingResult.recordAndSample();
            return others.shouldSample(parent, traceId, name, kind, attributes, links);
        }

        @Override
        public String getDescription() {
            return "KeepCuration{" + others.getDescription() + "}";
        }
    }
}
