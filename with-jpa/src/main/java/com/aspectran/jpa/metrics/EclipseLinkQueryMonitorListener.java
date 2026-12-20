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
package com.aspectran.jpa.metrics;

import org.eclipse.persistence.internal.databaseaccess.DatabaseCall;
import org.eclipse.persistence.queries.Call;
import org.eclipse.persistence.sessions.SessionEvent;
import org.eclipse.persistence.sessions.SessionEventAdapter;
import org.jspecify.annotations.NonNull;

/**
 * EclipseLink {@link SessionEventAdapter} that records executed SQL statements into
 * {@link JpaQueryMonitor} whenever a monitoring scope is active on the current thread.
 *
 * <p>Registered automatically via {@code eclipselink.session-event-listener} when
 * {@link com.aspectran.jpa.EntityManagerFactoryBean#setQueryMonitorEnabled(boolean)}
 * is enabled.</p>
 */
public class EclipseLinkQueryMonitorListener extends SessionEventAdapter {

    @Override
    public void postExecuteCall(@NonNull SessionEvent event) {
        if (!JpaQueryMonitor.isActive()) {
            return;
        }
        Call call = event.getCall();
        if (call instanceof DatabaseCall databaseCall) {
            JpaQueryMonitor.recordSql(databaseCall.getSQLString());
        } else if (call != null) {
            JpaQueryMonitor.recordSql(call.getLogString(null));
        }
    }

}
