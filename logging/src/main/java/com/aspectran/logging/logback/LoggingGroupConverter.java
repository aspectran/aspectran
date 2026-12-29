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
package com.aspectran.logging.logback;

import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.pattern.ClassicConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.aspectran.core.context.ActivityContext;
import com.aspectran.core.service.CoreService;
import com.aspectran.core.service.CoreServiceHolder;
import com.aspectran.logging.LoggingDefaults;
import com.aspectran.utils.StringUtils;
import com.aspectran.utils.logging.LoggingGroupHelper;
import org.jspecify.annotations.NonNull;

import java.util.Map;

/**
 * Logback pattern converter for {@code %loggingGroup}.
 * <p>Resolves the active logging group in the same order as
 * {@link com.aspectran.logging.LoggingGroupDiscriminator}:
 * thread-local {@link LoggingGroupHelper}, SLF4J MDC fallback,
 * current {@link ActivityContext} name, and finally the option default
 * or {@link LoggingDefaults#DEFAULT_LOGGING_GROUP}.</p>
 *
 * <p>Created: 2026-12-29</p>
 */
public class LoggingGroupConverter extends ClassicConverter {

    private String defaultValue = LoggingDefaults.DEFAULT_LOGGING_GROUP;

    /**
     * Registers {@code %loggingGroup} into Logback's global {@link PatternLayout} converter map
     * if not already registered.
     */
    public static void register() {
        PatternLayout.DEFAULT_CONVERTER_SUPPLIER_MAP.putIfAbsent("loggingGroup", LoggingGroupConverter::new);
    }

    @Override
    public void start() {
        String option = getFirstOption();
        if (StringUtils.hasText(option)) {
            this.defaultValue = option;
        }
        super.start();
    }

    @Override
    public String convert(@NonNull ILoggingEvent event) {
        String groupName = LoggingGroupHelper.get();
        if (groupName == null) {
            Map<String, String> mdcMap = event.getMDCPropertyMap();
            if (mdcMap != null) {
                groupName = mdcMap.get(LoggingGroupHelper.LOGGING_GROUP);
            }
        }
        if (groupName == null) {
            CoreService service = CoreServiceHolder.acquire();
            if (service != null) {
                ActivityContext context = service.getActivityContext();
                if (context != null && context.getName() != null) {
                    groupName = context.getName();
                }
            }
        }
        return (StringUtils.hasText(groupName) ? groupName : defaultValue);
    }

}
