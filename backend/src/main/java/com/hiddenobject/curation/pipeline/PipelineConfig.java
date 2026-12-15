package com.hiddenobject.curation.pipeline;

import com.hiddenobject.curation.CurationProperties;
import com.hiddenobject.curation.application.Drafts;
import com.hiddenobject.curation.application.Pipeline;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.GrpcChannelFactory;
import software.amazon.awssdk.services.s3.S3Client;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class PipelineConfig {

    /** The address is {@code spring.grpc.client.channels.pipeline.address}. It connects on the first call. */
    @Bean
    Pipeline pipeline(GrpcChannelFactory channels, Tracer tracer) {
        return new GrpcPipeline(channels.createChannel("pipeline"), tracer);
    }

    @Bean
    Drafts drafts(ObjectProvider<S3Client> r2, JsonMapper json, CurationProperties curation) {
        return new R2Drafts(r2, json, curation.draftsBucket(), curation.bundlesBucket());
    }
}
