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
package com.aspectran.daemon.command.builtins;

import com.aspectran.core.activity.request.ParameterMap;
import com.aspectran.core.context.logging.LoggerInfo;
import com.aspectran.core.context.logging.LoggingContextManager;
import com.aspectran.core.context.logging.LoggingContextManagerSupport;
import com.aspectran.core.context.logging.LoggingStatus;
import com.aspectran.daemon.command.AbstractCommand;
import com.aspectran.daemon.command.CommandParameters;
import com.aspectran.daemon.command.CommandRegistry;
import com.aspectran.daemon.command.CommandResult;
import com.aspectran.daemon.service.DaemonService;
import com.aspectran.utils.StringUtils;
import com.aspectran.utils.json.JsonBuilder;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Formatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Built-in daemon command for inspecting and dynamically controlling runtime logging
 * configuration, logger levels, and per-group overrides.
 * <p>Command name: "log" (namespace: "builtins").</p>
 *
 * <p>Created: 2026-12-29</p>
 */
public class LogCommand extends AbstractCommand {

    private static final String NAMESPACE = "builtins";

    private static final String COMMAND_NAME = "log";

    private final CommandDescriptor descriptor = new CommandDescriptor();

    public LogCommand(CommandRegistry registry) {
        super(registry);
    }

    @Override
    public CommandResult execute(CommandParameters parameters) {
        DaemonService daemonService = getCommandRegistry().getDaemonService();
        try {
            if (parameters == null) {
                return failed(error("No parameters specified for the log command."));
            }
            ParameterMap parameterMap = (isServiceAvailable() ?
                    getParameterMap(parameters) : parameters.getParameterMap());
            if (parameterMap == null) {
                parameterMap = new ParameterMap();
            }

            LoggingContextManager manager = findManager(daemonService);
            if (manager == null) {
                return failed(error("No active LoggingContextManager found."));
            }

            String mode = parameterMap.getParameter("mode");
            if (!StringUtils.hasText(mode)) {
                mode = "status";
            }
            boolean jsonFormat = "json".equalsIgnoreCase(parameterMap.getParameter("format"));

            return switch (mode.trim().toLowerCase()) {
                case "status" -> handleStatus(manager, jsonFormat);
                case "list" -> handleList(manager, parameterMap, jsonFormat);
                case "get" -> handleGet(manager, parameterMap, jsonFormat);
                case "set" -> handleSet(manager, parameterMap, jsonFormat);
                case "reset" -> handleReset(manager, parameterMap, jsonFormat);
                case "group-list" -> handleGroupList(manager, jsonFormat);
                case "group-set" -> handleGroupSet(manager, parameterMap, jsonFormat);
                case "group-reset" -> handleGroupReset(manager, parameterMap, jsonFormat);
                default -> failed(error("Unsupported log command mode: " + mode));
            };
        } catch (Exception e) {
            return failed(e);
        }
    }

    private CommandResult handleStatus(@NonNull LoggingContextManager manager, boolean jsonFormat) {
        LoggingStatus status = manager.getStatus();
        if (jsonFormat) {
            return success(toJson(statusMap(status)));
        }
        Formatter formatter = new Formatter();
        formatter.format("Engine Mode       : %s%n", status.engineMode());
        formatter.format("Logs Directory    : %s%n", StringUtils.nullToEmpty(status.logsDir()));
        formatter.format("Archived Logs Dir : %s%n", StringUtils.nullToEmpty(status.archivedLogsDir()));
        formatter.format("Charset           : %s%n", StringUtils.nullToEmpty(status.charset()));
        formatter.format("Active Appenders  : %s%n",
                status.activeAppenders().isEmpty() ? "(none)" : String.join(", ", status.activeAppenders()));
        formatter.format("Boot Log Replay   : %d events replayed%n", status.replayedBootEventCount());
        formatter.format("Group Overrides   : %d groups%n", status.groupOverrides().size());
        return success(formatter.toString());
    }

    private CommandResult handleList(
            @NonNull LoggingContextManager manager,
            @NonNull ParameterMap parameterMap,
            boolean jsonFormat) {
        String filter = parameterMap.getParameter("filter");
        boolean configuredOnly = !"false".equalsIgnoreCase(parameterMap.getParameter("configuredOnly"));
        if ("true".equalsIgnoreCase(parameterMap.getParameter("all"))) {
            configuredOnly = false;
        }
        List<LoggerInfo> loggers = manager.getLoggers(filter, configuredOnly);
        if (jsonFormat) {
            List<Map<String, Object>> list = loggers.stream().map(LogCommand::loggerInfoMap).toList();
            return success(toJson(list));
        }
        Formatter formatter = new Formatter();
        for (LoggerInfo info : loggers) {
            String configured = (info.configuredLevel() != null ? info.configuredLevel() : "(inherit)");
            formatter.format("%-50s | %-10s | %-10s%n", info.name(), configured, info.effectiveLevel());
        }
        return success(formatter.toString());
    }

    private CommandResult handleGet(
            @NonNull LoggingContextManager manager,
            @NonNull ParameterMap parameterMap,
            boolean jsonFormat) {
        String loggerName = parameterMap.getParameter("loggerName");
        if (!StringUtils.hasText(loggerName)) {
            return failed(error("loggerName must be specified."));
        }
        LoggerInfo info = manager.getLogger(loggerName);
        if (info == null) {
            return failed(error("Logger not found: " + loggerName));
        }
        if (jsonFormat) {
            return success(toJson(loggerInfoMap(info)));
        }
        Formatter formatter = new Formatter();
        formatter.format("Logger: %s%n", info.name());
        formatter.format("  Initial Level   : %s%n",
                info.initialLevel() != null ? info.initialLevel() : "(inherited)");
        formatter.format("  Configured Level: %s%n",
                info.configuredLevel() != null ? info.configuredLevel() : "(inherited)");
        formatter.format("  Effective Level : %s%n", info.effectiveLevel());
        formatter.format("  Additive        : %s%n", info.additive());
        formatter.format("  Appenders       : %s%n",
                info.appenderNames().isEmpty() ? "(none)" : String.join(", ", info.appenderNames()));
        return success(formatter.toString());
    }

    private CommandResult handleSet(
            @NonNull LoggingContextManager manager,
            @NonNull ParameterMap parameterMap,
            boolean jsonFormat) {
        String loggerName = parameterMap.getParameter("loggerName");
        String level = parameterMap.getParameter("level");
        if (!StringUtils.hasText(loggerName)) {
            return failed(error("loggerName must be specified."));
        }
        boolean updated = manager.setLoggerLevel(loggerName, level);
        LoggerInfo info = manager.getLogger(loggerName);
        if (jsonFormat) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("updated", updated);
            if (info != null) {
                map.put("logger", loggerInfoMap(info));
            }
            return success(toJson(map));
        }
        if (updated) {
            return success("Updated logger level: " + loggerName + " -> " +
                    (info != null ? info.effectiveLevel() : StringUtils.nullToEmpty(level)));
        }
        return success("Logger level unchanged: " + loggerName);
    }

    private CommandResult handleReset(
            @NonNull LoggingContextManager manager,
            @NonNull ParameterMap parameterMap,
            boolean jsonFormat) {
        String loggerName = parameterMap.getParameter("loggerName");
        if (!StringUtils.hasText(loggerName)) {
            return failed(error("loggerName must be specified."));
        }
        boolean updated = manager.resetLoggerLevel(loggerName);
        LoggerInfo info = manager.getLogger(loggerName);
        if (jsonFormat) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("updated", updated);
            if (info != null) {
                map.put("logger", loggerInfoMap(info));
            }
            return success(toJson(map));
        }
        if (!updated) {
            return failed(error("Cannot reset root logger level; specify an explicit level instead."));
        }
        return success("Reset logger level: " + loggerName + " (effective: " +
                (info != null ? info.effectiveLevel() : "INHERITED") + ")");
    }

    private CommandResult handleGroupList(@NonNull LoggingContextManager manager, boolean jsonFormat) {
        Map<String, Map<String, String>> overrides = manager.getGroupLoggerLevels();
        if (jsonFormat) {
            return success(toJson(overrides));
        }
        if (overrides.isEmpty()) {
            return success("No per-group logging overrides are currently active.");
        }
        Formatter formatter = new Formatter();
        for (Map.Entry<String, Map<String, String>> entry : overrides.entrySet()) {
            formatter.format("[%s]%n", entry.getKey());
            for (Map.Entry<String, String> rule : entry.getValue().entrySet()) {
                formatter.format("  %s = %s%n", rule.getKey(), rule.getValue());
            }
        }
        return success(formatter.toString());
    }

    private CommandResult handleGroupSet(
            @NonNull LoggingContextManager manager,
            @NonNull ParameterMap parameterMap,
            boolean jsonFormat) {
        String groupName = parameterMap.getParameter("groupName");
        String loggerName = parameterMap.getParameter("loggerName");
        String level = parameterMap.getParameter("level");
        if (!StringUtils.hasText(groupName) || !StringUtils.hasText(loggerName)) {
            return failed(error("groupName and loggerName must be specified."));
        }
        boolean updated = manager.setGroupLoggerLevel(groupName, loggerName, level);
        if (jsonFormat) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("updated", updated);
            map.put("groups", manager.getGroupLoggerLevels());
            return success(toJson(map));
        }
        return success("Updated group logger level: [group=" + groupName + "] " + loggerName +
                " -> " + (StringUtils.hasText(level) ? level.toUpperCase() : "INHERITED"));
    }

    private CommandResult handleGroupReset(
            @NonNull LoggingContextManager manager,
            @NonNull ParameterMap parameterMap,
            boolean jsonFormat) {
        String groupName = parameterMap.getParameter("groupName");
        boolean cleared = manager.resetGroupLoggerLevels(groupName);
        if (jsonFormat) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("cleared", cleared);
            map.put("groups", manager.getGroupLoggerLevels());
            return success(toJson(map));
        }
        if (StringUtils.hasText(groupName)) {
            return success(cleared ?
                    "Cleared overrides for logging group: " + groupName :
                    "No overrides found for logging group: " + groupName);
        }
        return success(cleared ?
                "Cleared all logging group overrides." :
                "No logging group overrides were active.");
    }

    @Nullable
    private LoggingContextManager findManager(@Nullable DaemonService daemonService) {
        ClassLoader cl = getClass().getClassLoader();
        if (daemonService != null && daemonService.getActivityContext() != null) {
            cl = daemonService.getActivityContext().getClassLoader();
        }
        return LoggingContextManagerSupport.find(cl);
    }

    @NonNull
    public static Map<String, Object> statusMap(@NonNull LoggingStatus status) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("engineMode", status.engineMode());
        map.put("logsDir", status.logsDir());
        map.put("archivedLogsDir", status.archivedLogsDir());
        map.put("charset", status.charset());
        map.put("activeAppenders", status.activeAppenders());
        map.put("replayedBootEventCount", status.replayedBootEventCount());
        map.put("groupOverrides", status.groupOverrides());
        return map;
    }

    @NonNull
    public static Map<String, Object> loggerInfoMap(@NonNull LoggerInfo info) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", info.name());
        map.put("initialLevel", info.initialLevel());
        map.put("configuredLevel", info.configuredLevel());
        map.put("effectiveLevel", info.effectiveLevel());
        map.put("additive", info.additive());
        map.put("appenderNames", info.appenderNames());
        return map;
    }

    @NonNull
    private String toJson(Object value) {
        return new JsonBuilder().nullWritable(true).put(value).toString();
    }

    @Override
    public Descriptor getDescriptor() {
        return descriptor;
    }

    private static class CommandDescriptor implements Descriptor {

        @Override
        public String getNamespace() {
            return NAMESPACE;
        }

        @Override
        public String getName() {
            return COMMAND_NAME;
        }

        @Override
        @NonNull
        public String getDescription() {
            return "Inspects and dynamically adjusts runtime logger and group levels";
        }

    }

}
