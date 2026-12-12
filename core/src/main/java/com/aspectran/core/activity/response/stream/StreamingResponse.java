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
package com.aspectran.core.activity.response.stream;

import com.aspectran.core.activity.Activity;
import com.aspectran.core.activity.response.Response;
import com.aspectran.core.activity.response.ResponseException;
import com.aspectran.core.adapter.ResponseAdapter;
import com.aspectran.core.context.rule.type.ResponseType;
import com.aspectran.utils.ToStringBuilder;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A {@link Response} that initiates a long-lived streaming channel and binds it
 * to a {@link StreamingResponder}.
 *
 * <p>Created: 2026-12-12</p>
 */
public class StreamingResponse implements Response {

    private static final Logger logger = LoggerFactory.getLogger(StreamingResponse.class);

    private static final ResponseType RESPONSE_TYPE = ResponseType.STREAM;

    private final StreamingResponder responder;

    /**
     * Instantiates a new {@code StreamingResponse} that resolves the responder
     * dynamically from the activity's {@code ProcessResult}.
     */
    public StreamingResponse() {
        this(null);
    }

    /**
     * Instantiates a new {@code StreamingResponse} with a specific {@link StreamingResponder}.
     * @param responder the streaming responder, or {@code null} to resolve from process results
     */
    public StreamingResponse(@Nullable StreamingResponder responder) {
        this.responder = responder;
    }

    /**
     * Returns the configured {@link StreamingResponder}, if any.
     * @return the responder, or {@code null}
     */
    @Nullable
    public StreamingResponder getResponder() {
        return responder;
    }

    @Override
    public void respond(@NonNull Activity activity) throws ResponseException {
        StreamingResponder target = this.responder;
        if (target == null && activity.getProcessResult() != null) {
            target = activity.getProcessResult().findStreamingResponder();
        }
        if (target == null) {
            return;
        }

        if (logger.isDebugEnabled()) {
            logger.debug("Response {}", toString(target));
        }

        ResponseAdapter responseAdapter = activity.getResponseAdapter();
        if (responseAdapter == null || !responseAdapter.isStreamingSupported()) {
            StreamingResponseException ex = new StreamingResponseException(
                    target, new UnsupportedOperationException(
                            "Streaming responses are not supported by " + responseAdapter));
            target.onInitError(ex);
            throw ex;
        }

        try {
            responseAdapter.prepareStream(target);
            target.prepare(responseAdapter);
            Long timeout = target.getTimeout();
            if (timeout == null) {
                timeout = activity.getTimeout();
            }
            ResponseStream stream = responseAdapter.openStream(timeout);
            target.initialize(stream);
            responseAdapter.onStreamInitialized(target);
        } catch (Exception e) {
            target.onInitError(e);
            throw new StreamingResponseException(target, e);
        }
    }

    @Override
    public ResponseType getResponseType() {
        return RESPONSE_TYPE;
    }

    @Override
    public String getContentType() {
        return null;
    }

    @Override
    public Response replicate() {
        throw new UnsupportedOperationException("Non-Replicable");
    }

    @Override
    public String toString() {
        return toString(null);
    }

    public String toString(@Nullable StreamingResponder responder) {
        ToStringBuilder tsb = new ToStringBuilder();
        tsb.appendForce("type", RESPONSE_TYPE);
        StreamingResponder actualResponder = (responder != null ? responder : this.responder);
        if (actualResponder != null) {
            tsb.append("responder", actualResponder.getClass().getName());
            tsb.append("timeout", actualResponder.getTimeout());
        }
        return tsb.toString();
    }

}
