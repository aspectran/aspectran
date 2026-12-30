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

import ch.qos.logback.core.Context;
import ch.qos.logback.core.model.Model;
import ch.qos.logback.core.model.processor.ModelHandlerBase;
import ch.qos.logback.core.model.processor.ModelHandlerException;
import ch.qos.logback.core.model.processor.ModelInterpretationContext;
import com.aspectran.core.context.env.EnvironmentProfiles;
import com.aspectran.utils.StringUtils;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * {@link ModelHandlerBase} for {@link AspectranProfileModel} that evaluates the
 * profile expression against Aspectran's {@link EnvironmentProfiles} and skips
 * the subtree when inactive.
 *
 * <p>Created: 2026-12-30</p>
 */
public class AspectranProfileModelHandler extends ModelHandlerBase {

    @Nullable
    private final EnvironmentProfiles profiles;

    /**
     * Creates a new handler bound to the given Logback context and Aspectran profiles.
     * @param context the Logback context
     * @param profiles the active {@link EnvironmentProfiles}, or {@code null}
     */
    public AspectranProfileModelHandler(@NonNull Context context, @Nullable EnvironmentProfiles profiles) {
        super(context);
        this.profiles = profiles;
    }

    @Override
    protected Class<AspectranProfileModel> getSupportedModelClass() {
        return AspectranProfileModel.class;
    }

    @Override
    public void handle(
            @NonNull ModelInterpretationContext mic,
            @NonNull Model model) throws ModelHandlerException {
        AspectranProfileModel profileModel = (AspectranProfileModel)model;
        String profileExpr = mic.subst(profileModel.getName());
        if (!StringUtils.hasText(profileExpr)) {
            addError("Empty profile expression on <aspectranProfile>");
            profileModel.deepMarkAsSkipped();
            return;
        }
        EnvironmentProfiles effectiveProfiles = (profiles != null ? profiles : new EnvironmentProfiles(null));
        try {
            if (!effectiveProfiles.matchesProfiles(profileExpr)) {
                profileModel.deepMarkAsSkipped();
            }
        } catch (IllegalArgumentException e) {
            addError("Invalid profile expression '" + profileExpr + "' on <aspectranProfile>", e);
            profileModel.deepMarkAsSkipped();
        }
    }

}
