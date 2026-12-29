package com.archive.extract;

import com.archive.archive.ArchiveService;
import com.archive.ontology.OntologyService;
import com.archive.ontology.ProposedPropertyService;
import com.archive.platform.PlatformClient;
import com.archive.relation.RelationService;
import com.archive.qianxun.LlmProperties;
import com.archive.qianxun.QianxunClient;
import com.archive.qianxun.QianxunExtractExpert;
import com.archive.qianxun.QianxunProperties;
import com.archive.store.HybridStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Path;

@Configuration
@EnableConfigurationProperties({QianxunProperties.class, LlmProperties.class})
public class ExtractConfig {
    @Bean
    public QianxunClient qianxunClient(QianxunProperties properties, LlmProperties llmProperties) {
        return new QianxunClient(properties, llmProperties);
    }

    @Bean(destroyMethod = "shutdown")
    public ExtractService extractService(
            OntologyService ontologyService,
            ArchiveService archiveService,
            QianxunClient qianxunClient,
            LlmProperties llmProperties,
            PlatformClient platformClient,
            HybridStore hybridStore,
            ProposedPropertyService proposedPropertyService,
            RelationService relationService,
            com.archive.avatar.AvatarService avatarService,
            com.archive.tag.TagService tagService,
            @Value("${archive.data-dir:./data}") String dataDir,
            @Value("${archive.extract.concurrency:2}") int concurrency,
            @Value("${archive.extract.rate-per-minute:60}") int ratePerMinute,
            @Value("${archive.extract.max-retries:1}") int maxRetries,
            @Value("${archive.extract.queue-capacity:100000}") int queueCapacity) {
        QianxunExtractExpert qianxunExpert = new QianxunExtractExpert(qianxunClient);
        FallbackExtractExpert extractExpert = new FallbackExtractExpert(qianxunClient, llmProperties);
        ExtractService extractService = ExtractService.open(
            ontologyService,
            archiveService,
            extractExpert,
            qianxunExpert,
            platformClient,
            hybridStore,
            Path.of(dataDir).resolve("uploads"),
            qianxunClient.properties().getAutoIngestThreshold(),
            concurrency,
            ratePerMinute,
            maxRetries,
            queueCapacity);
        extractService.attachProposedProperties(proposedPropertyService);
        extractService.attachRelationService(relationService);
        extractService.attachAvatarService(avatarService);
        extractService.attachTagService(tagService);
        return extractService;
    }

    @Bean
    public RelationService relationService(
            HybridStore hybridStore,
            ArchiveService archiveService,
            OntologyService ontologyService) {
        return RelationService.open(hybridStore, archiveService, ontologyService);
    }
}
