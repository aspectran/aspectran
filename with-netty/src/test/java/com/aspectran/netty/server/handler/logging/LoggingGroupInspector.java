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
package com.aspectran.netty.server.handler.logging;

import com.aspectran.utils.logging.LoggingGroupHelper;

/**
 * Test helper bean to inspect the active logging group during request execution.
 */
public class LoggingGroupInspector {

    public String getCurrentLoggingGroup() {
        String group = LoggingGroupHelper.get();
        return (group != null ? group : "none");
    }

}
