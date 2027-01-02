/*
 * Copyright (c) 2008-present The Aspectran Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.aspectran.core.scheduler.service;

import com.aspectran.core.component.schedule.ScheduleRuleRegistry;
import com.aspectran.core.component.schedule.ScheduledJobLockProvider;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.config.SchedulerConfig;
import com.aspectran.core.context.rule.ScheduleRule;
import com.aspectran.core.context.rule.ScheduledJobRule;
import com.aspectran.core.context.rule.params.TriggerExpressionParameters;
import com.aspectran.core.context.rule.type.MisfirePolicy;
import com.aspectran.core.context.rule.type.TriggerType;
import com.aspectran.core.scheduler.activity.ActivityJobListener;
import com.aspectran.core.scheduler.activity.ActivityLauncherJob;
import com.aspectran.core.service.AbstractServiceLifeCycle;
import com.aspectran.core.service.CoreService;
import com.aspectran.core.service.CoreServiceHolder;
import com.aspectran.utils.Assert;
import com.aspectran.utils.StringUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.quartz.CronScheduleBuilder;
import org.quartz.JobBuilder;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobListener;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Abstract base class for {@link SchedulerService} implementations that use the Quartz Scheduler.
 * <p>This class provides the core functionality for integrating with Quartz.
 * It manages the lifecycle of Quartz {@link Scheduler} instances, builds Quartz
 * {@link JobDetail}s and {@link Trigger}s from Aspectran's {@link ScheduleRule} configuration,
 * and handles the startup and shutdown of the schedulers.</p>
 */
public abstract class AbstractSchedulerService extends AbstractServiceLifeCycle implements SchedulerService {

    private static final Logger logger = LoggerFactory.getLogger(AbstractSchedulerService.class);

    private final Map<String, Scheduler> schedulerMap = new HashMap<>();

    private ScheduledJobLockProvider jobLockProvider;

    private int startDelaySeconds = 0;

    private boolean waitOnShutdown = false;

    private String loggingGroup;

    /**
     * Instantiates a new AbstractSchedulerService.
     * @param parentService the parent core service
     */
    AbstractSchedulerService(CoreService parentService) {
        super(parentService);
        Assert.notNull(parentService, "parentService must not be null");
    }

    @Override
    public ActivityContext getActivityContext() {
        Assert.state(getParentService().getActivityContext() != null,
                "No ActivityContext configured yet");
        return getParentService().getActivityContext();
    }

    @Override
    public ScheduledJobLockProvider getJobLockProvider() {
        if (jobLockProvider != null) {
            return jobLockProvider;
        }
        return CoreServiceHolder.getJobLockProvider();
    }

    @Override
    public void setJobLockProvider(ScheduledJobLockProvider jobLockProvider) {
        this.jobLockProvider = jobLockProvider;
    }

    @Override
    public int getStartDelaySeconds() {
        return startDelaySeconds;
    }

    /**
     * Set the number of seconds to wait before starting the scheduler.
     * @param startDelaySeconds the start delay in seconds
     */
    public void setStartDelaySeconds(int startDelaySeconds) {
        this.startDelaySeconds = startDelaySeconds;
    }

    @Override
    public boolean isWaitOnShutdown() {
        return waitOnShutdown;
    }

    /**
     * Set whether to wait for running jobs to complete on shutdown.
     * @param waitOnShutdown true to wait, false otherwise
     */
    public void setWaitOnShutdown(boolean waitOnShutdown) {
        this.waitOnShutdown = waitOnShutdown;
    }

    @Override
    public String getLoggingGroup() {
        return loggingGroup;
    }

    /**
     * Sets the logging group name for this service.
     * @param loggingGroup the logging group name
     */
    public void setLoggingGroup(@Nullable String loggingGroup) {
        this.loggingGroup = loggingGroup;
    }

    @Override
    public boolean isDerived() {
        return true;
    }

    /**
     * Returns all registered Quartz {@link Scheduler} instances.
     * @return a collection of schedulers
     */
    @Override
    public Collection<Scheduler> getSchedulers() {
        return schedulerMap.values();
    }

    /**
     * Returns the Quartz {@link Scheduler} instance for the given schedule ID.
     * @param scheduleId the ID of the schedule
     * @return the scheduler instance, or {@code null} if not found
     */
    @Override
    public Scheduler getScheduler(String scheduleId) {
        return schedulerMap.get(scheduleId);
    }

    /**
     * Adds a Quartz {@link Scheduler} instance to the internal map.
     * @param scheduleId the ID of the schedule
     * @param scheduler the scheduler instance
     */
    private void addScheduler(String scheduleId, Scheduler scheduler) {
        Assert.notNull(scheduleId, "scheduleId must not be null");
        Assert.notNull(scheduler, "scheduler must not be null");
        schedulerMap.put(scheduleId, scheduler);
    }

    /**
     * Clears all registered Quartz {@link Scheduler} instances.
     */
    private void clearSchedulers() {
        schedulerMap.clear();
    }

    /**
     * Builds all configured Quartz schedulers.
     * @throws Exception if an error occurs during scheduler creation
     */
    @Override
    protected void doStart() throws Exception {
        try {
            buildSchedulers();
        } catch (Exception e) {
            throw new SchedulerServiceException("Could not start " + getServiceName(), e);
        }
    }

    /**
     * Starts all configured Quartz schedulers after the service has become active.
     * @throws Exception if an error occurs during scheduler startup
     */
    @Override
    protected void doStarted() throws Exception {
        try {
            for (Scheduler scheduler : getSchedulers()) {
                logger.info("Starting scheduler '{}'", scheduler.getSchedulerName());

                // Listener attached to jobKey
                JobListener defaultJobListener = new ActivityJobListener(getLoggingGroup());
                scheduler.getListenerManager().addJobListener(defaultJobListener);

                scheduler.start();
            }
        } catch (Exception e) {
            throw new SchedulerServiceException("Could not start " + getServiceName(), e);
        }
        super.doStarted();
    }

    /**
     * Puts all configured Quartz schedulers into standby mode before the service stops.
     * @throws Exception if an error occurs while putting schedulers into standby mode
     */
    @Override
    protected void doStopping() throws Exception {
        try {
            for (Scheduler scheduler : getSchedulers()) {
                if (scheduler.isStarted() && !scheduler.isShutdown()) {
                    scheduler.standby();
                }
            }
        } catch (Exception e) {
            logger.warn("Could not put schedulers into standby mode during shutdown", e);
        }
        super.doStopping();
    }

    /**
     * Shuts down all registered Quartz schedulers.
     * @throws Exception if an error occurs during scheduler shutdown
     */
    @Override
    protected void doStop() throws Exception {
        try {
            for (Scheduler scheduler : getSchedulers()) {
                if (!scheduler.isShutdown()) {
                    logger.info("Shutting down the scheduler '{}' with waitForJobsToComplete={}",
                            scheduler.getSchedulerName(), isWaitOnShutdown());
                    scheduler.shutdown(isWaitOnShutdown());
                }
            }
            clearSchedulers();
        } catch (Exception e) {
            throw new SchedulerServiceException("Could not shutdown " + getServiceName(), e);
        }
    }

    /**
     * Builds all scheduler instances based on the {@link ScheduleRule}s defined in the context.
     * @throws SchedulerServiceException if an error occurs during building
     */
    private void buildSchedulers() throws SchedulerServiceException {
        ScheduleRuleRegistry scheduleRuleRegistry = getActivityContext().getScheduleRuleRegistry();
        if (scheduleRuleRegistry == null) {
            return;
        }

        Collection<ScheduleRule> scheduleRules = scheduleRuleRegistry.getScheduleRules();
        if (scheduleRules == null || scheduleRules.isEmpty()) {
            return;
        }

        try {
            for (ScheduleRule scheduleRule : scheduleRules) {
                Scheduler scheduler = createScheduler(scheduleRule);
                addScheduler(scheduleRule.getId(), scheduler);
            }
        } catch (Exception e) {
            throw new SchedulerServiceException("Could not start " + getServiceName(), e);
        }
    }

    /**
     * Creates a Quartz {@link Scheduler} instance and populates it with jobs and triggers
     * based on the provided {@link ScheduleRule}.
     * @param scheduleRule the schedule rule to process
     * @return a fully configured Quartz {@code Scheduler} instance
     * @throws SchedulerException if an error occurs during scheduler creation or job scheduling
     */
    @NonNull
    private Scheduler createScheduler(@NonNull ScheduleRule scheduleRule) throws SchedulerException {
        Scheduler scheduler = null;
        if (scheduleRule.getSchedulerBeanClass() != null) {
            scheduler = (Scheduler)getActivityContext().getBeanRegistry().getBean(scheduleRule.getSchedulerBeanClass());
        } else if (scheduleRule.getSchedulerBeanId() != null) {
            scheduler = getActivityContext().getBeanRegistry().getBean(scheduleRule.getSchedulerBeanId());
        }
        if (scheduler == null) {
            throw new SchedulerServiceException("No such scheduler bean; Invalid ScheduleRule " + scheduleRule);
        }

        List<ScheduledJobRule> jobRuleList = scheduleRule.getScheduledJobRuleList();
        for (ScheduledJobRule jobRule : jobRuleList) {
            JobDetail jobDetail = createJobDetail(jobRule);
            if (jobDetail != null) {
                String triggerName = jobDetail.getKey().getName();
                String triggerGroup = scheduleRule.getId();
                Trigger trigger = createTrigger(triggerName, triggerGroup, scheduleRule, getStartDelaySeconds());
                scheduler.scheduleJob(jobDetail, trigger);
            }
        }

        return scheduler;
    }

    /**
     * Creates a Quartz {@link JobDetail} from a {@link ScheduledJobRule}.
     * The job is configured to run {@link ActivityLauncherJob}, which executes an Aspectran translet.
     * @param jobRule the scheduled job rule
     * @return a configured {@code JobDetail}
     */
    private JobDetail createJobDetail(@NonNull ScheduledJobRule jobRule) {
        String jobName = jobRule.getTransletName();
        String jobGroup = jobRule.getScheduleRule().getId();

        JobDataMap jobDataMap = new JobDataMap();
        jobDataMap.put(SERVICE_DATA_KEY, this);
        jobDataMap.put(JOB_RULE_DATA_KEY, jobRule);

        return JobBuilder.newJob(ActivityLauncherJob.class)
                .withIdentity(jobName, jobGroup)
                .setJobData(jobDataMap)
                .build();
    }

    /**
     * Creates a Quartz {@link Trigger} from a {@link ScheduleRule}.
     * @param name the name of the trigger
     * @param group the group of the trigger
     * @param scheduleRule the schedule rule containing trigger details
     * @param startDelaySeconds seconds to delay the start of the trigger
     * @return a configured {@code Trigger}
     */
    private Trigger createTrigger(
            String name, String group, @NonNull ScheduleRule scheduleRule, final int startDelaySeconds) {
        TriggerExpressionParameters expressionParameters = scheduleRule.getTriggerExpressionParameters();
        int startDelaySecondsToUse = startDelaySeconds;
        if (expressionParameters.getStartDelaySeconds() != null) {
            startDelaySecondsToUse += expressionParameters.getStartDelaySeconds();
        }

        Date firstFireTime;
        if (startDelaySecondsToUse > 0) {
            firstFireTime = new Date(System.currentTimeMillis() + (startDelaySecondsToUse * 1000L));
        } else {
            firstFireTime = new Date();
        }

        if (scheduleRule.getTriggerType() == TriggerType.SIMPLE) {
            Long intervalInMilliseconds = expressionParameters.getIntervalInMilliseconds();
            Integer intervalInSeconds = expressionParameters.getIntervalInSeconds();
            Integer intervalInMinutes = expressionParameters.getIntervalInMinutes();
            Integer intervalInHours = expressionParameters.getIntervalInHours();
            Integer repeatCount = expressionParameters.getRepeatCount();
            Boolean repeatForever = expressionParameters.getRepeatForever();

            SimpleScheduleBuilder builder = SimpleScheduleBuilder.simpleSchedule();
            if (intervalInMilliseconds != null) {
                builder.withIntervalInMilliseconds(intervalInMilliseconds);
            }
            if (intervalInSeconds != null) {
                builder.withIntervalInSeconds(intervalInSeconds);
            }
            if (intervalInMinutes != null) {
                builder.withIntervalInMinutes(intervalInMinutes);
            }
            if (intervalInHours != null) {
                builder.withIntervalInHours(intervalInHours);
            }
            if (repeatCount != null) {
                builder.withRepeatCount(repeatCount);
            }
            if (Boolean.TRUE.equals(repeatForever)) {
                builder.repeatForever();
            }

            String misfirePolicyAlias = expressionParameters.getMisfirePolicy();
            MisfirePolicy misfirePolicy = MisfirePolicy.resolve(misfirePolicyAlias);
            if (misfirePolicy == MisfirePolicy.IGNORE_MISFIRES) {
                builder.withMisfireHandlingInstructionIgnoreMisfires();
            } else if (misfirePolicy == MisfirePolicy.FIRE_NOW) {
                builder.withMisfireHandlingInstructionFireNow();
            } else if (misfirePolicy == MisfirePolicy.RESCHEDULE_NOW_WITH_EXISTING_REPEAT_COUNT) {
                builder.withMisfireHandlingInstructionNowWithExistingCount();
            } else if (misfirePolicy == MisfirePolicy.RESCHEDULE_NOW_WITH_REMAINING_REPEAT_COUNT) {
                builder.withMisfireHandlingInstructionNowWithRemainingCount();
            } else if (misfirePolicy == MisfirePolicy.RESCHEDULE_NEXT_WITH_EXISTING_COUNT) {
                builder.withMisfireHandlingInstructionNextWithExistingCount();
            } else if (misfirePolicy == MisfirePolicy.RESCHEDULE_NEXT_WITH_REMAINING_COUNT) {
                builder.withMisfireHandlingInstructionNextWithRemainingCount();
            } else if (misfirePolicy == MisfirePolicy.SMART_POLICY || misfirePolicy == null) {
                if (misfirePolicyAlias != null && misfirePolicy == null) {
                    throw new IllegalArgumentException("Unknown misfire policy \"" + misfirePolicyAlias +
                            "\" for SimpleTrigger; Invalid ScheduleRule " + scheduleRule);
                }
            } else {
                throw new IllegalArgumentException("Unsupported misfire policy \"" + misfirePolicy +
                        "\" for SimpleTrigger; Invalid ScheduleRule " + scheduleRule);
            }

            return TriggerBuilder.newTrigger()
                    .withIdentity(name, group)
                    .startAt(firstFireTime)
                    .withSchedule(builder)
                    .build();
        } else {
            String expression = expressionParameters.getExpression();
            CronScheduleBuilder cronSchedule = CronScheduleBuilder.cronSchedule(expression);

            String misfirePolicyAlias = expressionParameters.getMisfirePolicy();
            MisfirePolicy misfirePolicy = MisfirePolicy.resolve(misfirePolicyAlias);
            if (misfirePolicy == MisfirePolicy.IGNORE_MISFIRES) {
                cronSchedule.withMisfireHandlingInstructionIgnoreMisfires();
            } else if (misfirePolicy == MisfirePolicy.FIRE_ONCE_NOW) {
                cronSchedule.withMisfireHandlingInstructionFireAndProceed();
            } else if (misfirePolicy == MisfirePolicy.DO_NOTHING) {
                cronSchedule.withMisfireHandlingInstructionDoNothing();
            } else if (misfirePolicy == MisfirePolicy.SMART_POLICY || misfirePolicy == null) {
                if (misfirePolicyAlias != null && misfirePolicy == null) {
                    throw new IllegalArgumentException("Unknown misfire policy \"" + misfirePolicyAlias +
                            "\" for CronTrigger; Invalid ScheduleRule " + scheduleRule);
                }
            } else {
                throw new IllegalArgumentException("Unsupported misfire policy \"" + misfirePolicy +
                        "\" for CronTrigger; Invalid ScheduleRule " + scheduleRule);
            }

            return TriggerBuilder.newTrigger()
                    .withIdentity(name, group)
                    .startAt(firstFireTime)
                    .withSchedule(cronSchedule)
                    .build();
        }
    }

    /**
     * Configures this service from a {@link SchedulerConfig} object.
     * @param schedulerConfig the configuration object
     */
    protected void configure(@NonNull SchedulerConfig schedulerConfig) {
        if (schedulerConfig.hasStartDelaySeconds()) {
            int startDelaySeconds = schedulerConfig.getStartDelaySeconds();
            if (startDelaySeconds < 0) {
                startDelaySeconds = 3;
                if (logger.isDebugEnabled()) {
                    logger.debug("Scheduler option 'startDelaySeconds' is not specified, defaulting to 3 seconds.");
                }
            }
            setStartDelaySeconds(startDelaySeconds);
        }

        if (schedulerConfig.hasWaitOnShutdown()) {
            setWaitOnShutdown(schedulerConfig.isWaitOnShutdown());
        }

        if (StringUtils.hasText(getParentService().getContextName())) {
            setLoggingGroup(getParentService().getContextName());
        }
    }

}
