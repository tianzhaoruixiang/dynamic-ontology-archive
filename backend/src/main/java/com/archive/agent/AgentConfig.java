package com.archive.agent;

import com.archive.archive.ArchiveService;
import com.archive.extract.ExtractService;
import com.archive.ontology.OntologyService;
import com.archive.platform.CurrentUser;
import com.archive.qianxun.QianxunClient;
import com.archive.qianxun.QianxunOntologyExpert;
import com.archive.qianxun.QianxunReviewExpert;
import com.archive.qianxun.QianxunTagExpert;
import com.archive.tag.TagService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

@Configuration
@EnableScheduling
public class AgentConfig {
    @Bean
    public TaggingJob taggingJob(
            ArchiveService archiveService,
            TagService tagService,
            QianxunClient qianxunClient,
            @Value("${archive.storage:memory}") String storage,
            @Value("${archive.data-dir:./data}") String dataDir,
            @Value("${archive.tagging.threshold:0.90}") double threshold,
            @Value("${archive.tagging.concurrency:2}") int concurrency,
            @Value("${archive.tagging.rate-per-minute:60}") int ratePerMinute,
            @Value("${archive.tagging.user-id:1}") long userId) {
        CurrentUser taskUser = new CurrentUser(
            userId, "tagging-task", "打标任务", 10000, List.of("ADMIN"), Set.of("*"));
        TagExpert expert = new QianxunTagExpert(qianxunClient);
        TaggingJob job = "file".equalsIgnoreCase(storage)
            ? TaggingJob.persistent(
                archiveService, tagService, expert, taskUser, threshold, concurrency, ratePerMinute, Path.of(dataDir))
            : new TaggingJob(
                archiveService, tagService, expert, taskUser, threshold, concurrency, ratePerMinute, 60_000L, null);
        archiveService.setSubjectChangeListener(job::markChanged);
        tagService.setSubjectChangeListener(job::markChanged);
        job.seedNeverTaggedSubjects();
        return job;
    }

    @Bean
    public AgentAssistService agentAssistService(
            OntologyService ontologyService,
            ExtractService extractService,
            TaggingJob taggingJob,
            QianxunClient qianxunClient) {
        return new AgentAssistService(
            ontologyService,
            extractService,
            taggingJob,
            new QianxunOntologyExpert(qianxunClient),
            new QianxunReviewExpert(qianxunClient));
    }

    @Bean
    public TaggingScheduler taggingScheduler(TaggingJob taggingJob) {
        return new TaggingScheduler(taggingJob);
    }

    public static class TaggingScheduler {
        private final TaggingJob taggingJob;

        public TaggingScheduler(TaggingJob taggingJob) {
            this.taggingJob = taggingJob;
        }

        @Scheduled(cron = "${archive.tagging.cron:0 0 2 * * *}")
        public void runDaily() {
            taggingJob.runOnce();
        }
    }
}
