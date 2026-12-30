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
package com.aspectran.shell.command.builtins;

import com.aspectran.core.context.logging.LoggerInfo;
import com.aspectran.core.context.logging.LoggingContextManager;
import com.aspectran.core.context.logging.LoggingContextManagerSupport;
import com.aspectran.core.context.logging.LoggingStatus;
import com.aspectran.shell.command.AbstractCommand;
import com.aspectran.shell.command.CommandRegistry;
import com.aspectran.shell.command.option.Arguments;
import com.aspectran.shell.command.option.Option;
import com.aspectran.shell.command.option.ParsedOptions;
import com.aspectran.shell.console.ShellConsole;
import com.aspectran.shell.service.ShellService;
import com.aspectran.utils.StringUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Built-in command for inspecting and dynamically controlling runtime logging configuration,
 * logger levels, and per-group overrides.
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

        addOption(Option.builder("s")
                .longName("status")
                .desc("Displays active logging engine status, directories, and appenders")
                .build());
        addOption(Option.builder("l")
                .longName("list")
                .hasValue()
                .optionalValue()
                .valueName("pattern")
                .desc("Lists configured loggers or filters them by substring")
                .build());
        addOption(Option.builder("la")
                .longName("list-all")
                .hasValue()
                .optionalValue()
                .valueName("pattern")
                .desc("Lists all loggers, including inherited ones without an explicit level, or filters them by substring")
                .build());
        addOption(Option.builder("g")
                .longName("get")
                .hasValue()
                .valueName("logger")
                .desc("Displays configured and effective levels for a specific logger")
                .build());
        addOption(Option.builder("h")
                .longName("help")
                .desc("Display help for this command")
                .build());

        Arguments arguments = touchArguments();
        arguments.put("<subcommand> [args...]",
                "Subcommands: status | list [pattern] | list-all [pattern] | get <logger> | set <logger> <level> | " +
                        "reset <logger> | group list | group set <group> <logger> <level> | group reset [group]");
        arguments.setRequired(false);
    }

    @Override
    public void execute(@NonNull ParsedOptions options, @NonNull ShellConsole console) throws Exception {
        if (options.hasOption("help")) {
            printHelp(console);
            return;
        }

        LoggingContextManager manager = findManager();
        if (manager == null) {
            console.writeError("No active LoggingContextManager found. Ensure aspectran-logging is on the classpath.");
            return;
        }

        if (options.hasOption("status")) {
            printStatus(manager, console);
            return;
        }
        if (options.hasOption("list")) {
            printLoggers(manager, console, options.getValue("list"), true);
            return;
        }
        if (options.hasOption("list-all")) {
            printLoggers(manager, console, options.getValue("list-all"), false);
            return;
        }
        if (options.hasOption("get")) {
            printLogger(manager, console, options.getValue("get"));
            return;
        }

        List<String> args = options.getArgList();
        if (args.isEmpty()) {
            printQuickHelp(console);
            return;
        }

        String subcommand = args.get(0).toLowerCase();
        switch (subcommand) {
            case "status" -> printStatus(manager, console);
            case "list" -> {
                String pattern = (args.size() > 1 ? args.get(1) : null);
                printLoggers(manager, console, pattern, true);
            }
            case "list-all" -> {
                String pattern = (args.size() > 1 ? args.get(1) : null);
                printLoggers(manager, console, pattern, false);
            }
            case "get" -> {
                if (args.size() < 2) {
                    console.writeError("Usage: log get <loggerName>");
                    return;
                }
                printLogger(manager, console, args.get(1));
            }
            case "set" -> {
                if (args.size() < 3) {
                    console.writeError("Usage: log set <loggerName> <level>");
                    return;
                }
                setLoggerLevel(manager, console, args.get(1), args.get(2));
            }
            case "reset" -> {
                if (args.size() < 2) {
                    console.writeError("Usage: log reset <loggerName>");
                    return;
                }
                resetLoggerLevel(manager, console, args.get(1));
            }
            case "group" -> handleGroupCommand(manager, console, args);
            default -> {
                console.writeError("Unknown subcommand: " + args.getFirst());
                printQuickHelp(console);
            }
        }
    }

    private void handleGroupCommand(
            @NonNull LoggingContextManager manager,
            @NonNull ShellConsole console,
            @NonNull List<String> args) {
        if (args.size() < 2) {
            console.writeError("Usage: log group <list|set|reset> ...");
            return;
        }
        String action = args.get(1).toLowerCase();
        switch (action) {
            case "list" -> printGroupOverrides(manager, console);
            case "set" -> {
                if (args.size() < 5) {
                    console.writeError("Usage: log group set <groupName> <loggerName> <level>");
                    return;
                }
                String groupName = args.get(2);
                String loggerName = args.get(3);
                String level = args.get(4);
                try {
                    manager.setGroupLoggerLevel(groupName, loggerName, level);
                    console.writeLine("Updated group logger level: [group=%s] %s -> %s",
                            groupName, loggerName, level.toUpperCase());
                } catch (IllegalArgumentException e) {
                    console.writeError(e.getMessage());
                }
            }
            case "reset" -> {
                String groupName = (args.size() > 2 ? args.get(2) : null);
                boolean cleared = manager.resetGroupLoggerLevels(groupName);
                if (groupName != null) {
                    console.writeLine(cleared ?
                            "Cleared overrides for logging group: " + groupName :
                            "No overrides found for logging group: " + groupName);
                } else {
                    console.writeLine(cleared ?
                            "Cleared all logging group overrides." :
                            "No logging group overrides were active.");
                }
            }
            default -> console.writeError("Unknown group action: " + args.get(1));
        }
    }

    private void printStatus(@NonNull LoggingContextManager manager, @NonNull ShellConsole console) {
        LoggingStatus status = manager.getStatus();
        console.writeLine("Engine Mode       : %s", status.engineMode());
        console.writeLine("Logs Directory    : %s", StringUtils.nullToEmpty(status.logsDir()));
        console.writeLine("Archived Logs Dir : %s", StringUtils.nullToEmpty(status.archivedLogsDir()));
        console.writeLine("Charset           : %s", StringUtils.nullToEmpty(status.charset()));
        console.writeLine("Active Appenders  : %s",
                status.activeAppenders().isEmpty() ? "(none)" : String.join(", ", status.activeAppenders()));
        console.writeLine("Boot Log Replay   : %d events replayed", status.replayedBootEventCount());
        console.writeLine("Group Overrides   : %d groups", status.groupOverrides().size());
    }

    private void printLoggers(
            @NonNull LoggingContextManager manager,
            @NonNull ShellConsole console,
            @Nullable String pattern,
            boolean configuredOnly) {
        List<LoggerInfo> loggers = manager.getLoggers(pattern, configuredOnly);
        console.writeLine("-%-50s-+-%-10s-+-%-10s-",
                "--------------------------------------------------", "----------", "----------");
        console.writeLine(" %-50s | %-10s | %-10s ", "Logger Name", "Configured", "Effective");
        console.writeLine("-%-50s-+-%-10s-+-%-10s-",
                "--------------------------------------------------", "----------", "----------");
        for (LoggerInfo info : loggers) {
            String configured = (info.configuredLevel() != null ? info.configuredLevel() : "(inherit)");
            console.writeLine(" %-50s | %-10s | %-10s ",
                    info.name(), configured, info.effectiveLevel());
        }
        console.writeLine("-%-50s-+-%-10s-+-%-10s-",
                "--------------------------------------------------", "----------", "----------");
        console.writeLine("Total: %d loggers", loggers.size());
    }

    private void printLogger(
            @NonNull LoggingContextManager manager,
            @NonNull ShellConsole console,
            @NonNull String loggerName) {
        LoggerInfo info = manager.getLogger(loggerName);
        if (info == null) {
            console.writeError("Logger not found: " + loggerName);
            return;
        }
        console.writeLine("Logger: %s", info.name());
        console.writeLine("  Initial Level   : %s",
                info.initialLevel() != null ? info.initialLevel() : "(inherited)");
        console.writeLine("  Configured Level: %s",
                info.configuredLevel() != null ? info.configuredLevel() : "(inherited)");
        console.writeLine("  Effective Level : %s", info.effectiveLevel());
        console.writeLine("  Additive        : %s", info.additive());
        console.writeLine("  Appenders       : %s",
                info.appenderNames().isEmpty() ? "(none)" : String.join(", ", info.appenderNames()));
    }

    private void setLoggerLevel(
            @NonNull LoggingContextManager manager,
            @NonNull ShellConsole console,
            @NonNull String loggerName,
            @NonNull String level) {
        try {
            boolean updated = manager.setLoggerLevel(loggerName, level);
            if (updated) {
                LoggerInfo info = manager.getLogger(loggerName);
                String resolved = (info != null ? info.effectiveLevel() : level.toUpperCase());
                console.writeLine("Updated logger level: %s -> %s", loggerName, resolved);
            } else {
                console.writeLine("Logger level unchanged: %s", loggerName);
            }
        } catch (IllegalArgumentException e) {
            console.writeError(e.getMessage());
        }
    }

    private void resetLoggerLevel(
            @NonNull LoggingContextManager manager,
            @NonNull ShellConsole console,
            @NonNull String loggerName) {
        boolean updated = manager.resetLoggerLevel(loggerName);
        if (updated) {
            LoggerInfo info = manager.getLogger(loggerName);
            String effective = (info != null ? info.effectiveLevel() : "INHERITED");
            console.writeLine("Reset logger level: %s (effective: %s)", loggerName, effective);
        } else {
            console.writeError("Cannot reset root logger level; specify an explicit level instead.");
        }
    }

    private void printGroupOverrides(@NonNull LoggingContextManager manager, @NonNull ShellConsole console) {
        Map<String, Map<String, String>> overrides = manager.getGroupLoggerLevels();
        if (overrides.isEmpty()) {
            console.writeLine("No per-group logging overrides are currently active.");
            return;
        }
        for (Map.Entry<String, Map<String, String>> entry : overrides.entrySet()) {
            console.writeLine("[%s]", entry.getKey());
            for (Map.Entry<String, String> rule : entry.getValue().entrySet()) {
                console.writeLine("  %s = %s", rule.getKey(), rule.getValue());
            }
        }
    }

    @Nullable
    private LoggingContextManager findManager() {
        ClassLoader cl = getClass().getClassLoader();
        ShellService shellService = getCommandRegistry().getShellCommander().getShellService();
        if (shellService != null && shellService.getActivityContext() != null) {
            cl = shellService.getActivityContext().getClassLoader();
        }
        return LoggingContextManagerSupport.find(cl);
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

        @Override
        @Nullable
        public String getUsage() {
            return null;
        }

    }

}
