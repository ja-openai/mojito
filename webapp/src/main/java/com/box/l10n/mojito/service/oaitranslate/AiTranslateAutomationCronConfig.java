package com.box.l10n.mojito.service.oaitranslate;

import java.util.TimeZone;
import org.quartz.CronTrigger;
import org.quartz.JobDetail;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.quartz.CronTriggerFactoryBean;
import org.springframework.scheduling.quartz.JobDetailFactoryBean;

@Profile("!disablescheduling")
@Configuration
public class AiTranslateAutomationCronConfig {

  @Bean
  public JobDetailFactoryBean dailyTranslationRecommendations() {
    JobDetailFactoryBean job = new JobDetailFactoryBean();
    job.setJobClass(DailyTranslationRecommendationJob.class);
    job.setDescription("Recompute translation prompt and context choices for repositories");
    job.setDurability(true);
    return job;
  }

  @Bean
  public CronTriggerFactoryBean triggerDailyTranslationRecommendations(
      @Qualifier("dailyTranslationRecommendations") JobDetail job) {
    CronTriggerFactoryBean trigger = new CronTriggerFactoryBean();
    trigger.setJobDetail(job);
    trigger.setCronExpression("0 30 3 * * ?");
    trigger.setTimeZone(TimeZone.getTimeZone("UTC"));
    trigger.setMisfireInstruction(CronTrigger.MISFIRE_INSTRUCTION_DO_NOTHING);
    return trigger;
  }

  @Bean(name = "aiTranslateAutomationCron")
  public JobDetailFactoryBean jobDetailAiTranslateAutomationCron() {
    JobDetailFactoryBean jobDetailFactory = new JobDetailFactoryBean();
    jobDetailFactory.setJobClass(AiTranslateAutomationCronJob.class);
    jobDetailFactory.setDescription("Schedule automatic AI translate backlog jobs");
    jobDetailFactory.setDurability(true);
    return jobDetailFactory;
  }
}
