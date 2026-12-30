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

import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.core.joran.spi.ElementSelector;
import ch.qos.logback.core.joran.spi.RuleStore;
import ch.qos.logback.core.joran.spi.SimpleRuleStore;
import ch.qos.logback.core.model.processor.DefaultProcessor;
import com.aspectran.core.context.env.EnvironmentProfiles;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * Aspectran-aware {@link JoranConfigurator} that enables {@code <aspectranProfile name="...">}
 * conditional blocks inside external Logback XML files and included resources.
 *
 * <p>Created: 2026-12-30</p>
 */
public class AspectranJoranConfigurator extends JoranConfigurator {

    @Nullable
    private final EnvironmentProfiles profiles;

    /**
     * Instantiates a new AspectranJoranConfigurator.
     * @param profiles the resolved {@link EnvironmentProfiles}, or {@code null}
     */
    public AspectranJoranConfigurator(@Nullable EnvironmentProfiles profiles) {
        this.profiles = profiles;
    }

    @Override
    public void addElementSelectorAndActionAssociations(@NonNull RuleStore ruleStore) {
        super.addElementSelectorAndActionAssociations(ruleStore);
        ruleStore.addRule(new ElementSelector("*/aspectranProfile"), AspectranProfileAction::new);
        if (ruleStore instanceof SimpleRuleStore simpleRuleStore) {
            simpleRuleStore.addTransparentPathPart("aspectranProfile");
        }
    }

    @Override
    protected void addModelHandlerAssociations(@NonNull DefaultProcessor defaultProcessor) {
        // Register before super so AllowModelFilter(AspectranProfileModel) precedes DenyAllModelFilter
        defaultProcessor.addHandler(AspectranProfileModel.class,
                (ctx, mic) -> new AspectranProfileModelHandler(ctx, profiles));
        super.addModelHandlerAssociations(defaultProcessor);
    }

    @Override
    protected JoranConfigurator makeAnotherInstance() {
        AspectranJoranConfigurator another = new AspectranJoranConfigurator(profiles);
        another.setContext(this.context);
        return another;
    }

}
