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
package com.aspectran.core.scheduler.activity;

import com.aspectran.core.component.schedule.ScheduledJobLockProvider;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.context.rule.ScheduleRule;
import com.aspectran.core.context.rule.ScheduledJobRule;
import com.aspectran.core.scheduler.service.SchedulerService;
import com.aspectran.utils.logging.LoggingGroupHelper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.quartz.JobKey;

import java.lang.reflect.Proxy;
import java.util.Date;
import java.util.concurrent.atomic.AtomicReference;

import static com.aspectran.core.scheduler.service.SchedulerService.JOB_RULE_DATA_KEY;
import static com.aspectran.core.scheduler.service.SchedulerService.SERVICE_DATA_KEY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Test cases verifying {@link LoggingGroupHelper} lifecycle and leak prevention
 * in {@link ActivityJobListener} and {@link ActivityLauncherJob}.
 *
 * <p>Created: 2027-01-02</p>
 */
class ActivityJobLoggingGroupTest {

    @AfterEach
    void tearDown() {
        LoggingGroupHelper.clear();
    }

    @Test
    void testActivityJobListenerClearsLoggingGroupAfterExecution() {
        ActivityJobListener listener = new ActivityJobListener("orders");
        JobExecutionContext context = createJobExecutionContext(new JobDataMap());

        listener.jobToBeExecuted(context);
        assertEquals("orders", LoggingGroupHelper.get());

        listener.jobWasExecuted(context, null);
        assertNull(LoggingGroupHelper.get());
    }

    @Test
    void testActivityJobListenerClearsLoggingGroupOnFailureAndVeto() {
        ActivityJobListener listener = new ActivityJobListener("orders");
        JobExecutionContext context = createJobExecutionContext(new JobDataMap());

        listener.jobToBeExecuted(context);
        assertEquals("orders", LoggingGroupHelper.get());

        listener.jobWasExecuted(context, new JobExecutionException("boom"));
        assertNull(LoggingGroupHelper.get());

        LoggingGroupHelper.set("stale");
        listener.jobExecutionVetoed(context);
        assertNull(LoggingGroupHelper.get());
    }

    @Test
    void testActivityJobListenerClearsLoggingGroupWhenJobToBeExecutedThrows() {
        ActivityJobListener listener = new ActivityJobListener("orders");
        JobExecutionContext throwingContext = (JobExecutionContext) Proxy.newProxyInstance(
                JobExecutionContext.class.getClassLoader(),
                new Class<?>[] { JobExecutionContext.class },
                (proxy, method, args) -> {
                    if ("getJobDetail".equals(method.getName())) {
                        throw new AssertionError("unexpected failure");
                    }
                    return null;
                });

        assertThrows(AssertionError.class, () -> listener.jobToBeExecuted(throwingContext));
        assertNull(LoggingGroupHelper.get());
    }

    @Test
    void testActivityJobListenerWithoutGroupClearsStaleThreadLocal() {
        ActivityJobListener listener = new ActivityJobListener(null);
        JobExecutionContext context = createJobExecutionContext(new JobDataMap());

        LoggingGroupHelper.set("stale");
        listener.jobToBeExecuted(context);
        assertNull(LoggingGroupHelper.get());

        LoggingGroupHelper.set("stale");
        listener.jobExecutionVetoed(context);
        assertNull(LoggingGroupHelper.get());
    }

    @Test
    void testActivityLauncherJobRestoresLoggingGroupWhenSkippedByLock() throws Exception {
        ScheduleRule scheduleRule = ScheduleRule.newInstance("dailySchedule");
        ScheduledJobRule jobRule = ScheduledJobRule.newInstance(scheduleRule, "testTranslet", false);

        AtomicReference<String> seenDuringLock = new AtomicReference<>();
        ScheduledJobLockProvider lockProvider = new ScheduledJobLockProvider() {
            @Override
            public boolean lock(String lockKey) {
                seenDuringLock.set(LoggingGroupHelper.get());
                return false;
            }

            @Override
            public void unlock(String lockKey) {
            }
        };

        ActivityContext activityContext = (ActivityContext) Proxy.newProxyInstance(
                ActivityContext.class.getClassLoader(),
                new Class<?>[] { ActivityContext.class },
                (proxy, method, args) -> "getName".equals(method.getName()) ? "orders" : null);

        SchedulerService service = (SchedulerService) Proxy.newProxyInstance(
                SchedulerService.class.getClassLoader(),
                new Class<?>[] { SchedulerService.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "isActive" -> true;
                    case "getLoggingGroup" -> "orders";
                    case "getJobLockProvider" -> lockProvider;
                    case "getActivityContext" -> activityContext;
                    default -> null;
                });

        JobDataMap jobDataMap = new JobDataMap();
        jobDataMap.put(JOB_RULE_DATA_KEY, jobRule);
        jobDataMap.put(SERVICE_DATA_KEY, service);
        JobExecutionContext context = createJobExecutionContext(jobDataMap);

        ActivityLauncherJob job = new ActivityLauncherJob();
        job.execute(context);

        assertEquals("orders", seenDuringLock.get());
        assertNull(LoggingGroupHelper.get());
    }

    private JobExecutionContext createJobExecutionContext(JobDataMap jobDataMap) {
        JobDetail jobDetail = (JobDetail) Proxy.newProxyInstance(
                JobDetail.class.getClassLoader(),
                new Class<?>[] { JobDetail.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getKey" -> new JobKey("testJob", "testGroup");
                    case "getJobDataMap" -> jobDataMap;
                    default -> null;
                });

        Date now = new Date();
        return (JobExecutionContext) Proxy.newProxyInstance(
                JobExecutionContext.class.getClassLoader(),
                new Class<?>[] { JobExecutionContext.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getJobDetail" -> jobDetail;
                    case "getScheduledFireTime", "getFireTime" -> now;
                    case "isRecovering" -> false;
                    case "getRefireCount" -> 0;
                    case "getJobRunTime" -> 1L;
                    default -> null;
                });
    }

}
