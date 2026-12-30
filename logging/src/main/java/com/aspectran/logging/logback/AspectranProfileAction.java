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

import ch.qos.logback.core.joran.action.BaseModelAction;
import ch.qos.logback.core.joran.spi.SaxEventInterpretationContext;
import ch.qos.logback.core.model.Model;
import com.aspectran.utils.StringUtils;
import org.jspecify.annotations.NonNull;
import org.xml.sax.Attributes;

/**
 * Joran action that builds an {@link AspectranProfileModel} from an
 * {@code <aspectranProfile name="...">} element in Logback XML.
 *
 * <p>Created: 2026-12-30</p>
 */
public class AspectranProfileAction extends BaseModelAction {

    private static final String NAME_ATTRIBUTE = "name";

    @Override
    protected boolean validPreconditions(
            @NonNull SaxEventInterpretationContext seic,
            @NonNull String name,
            @NonNull Attributes attributes) {
        String profileExpr = attributes.getValue(NAME_ATTRIBUTE);
        if (!StringUtils.hasText(profileExpr)) {
            addError("Missing \"name\" attribute on <aspectranProfile> element " +
                    getLineColStr(seic));
            return false;
        }
        return true;
    }

    @Override
    @NonNull
    protected Model buildCurrentModel(
            @NonNull SaxEventInterpretationContext seic,
            @NonNull String name,
            @NonNull Attributes attributes) {
        AspectranProfileModel model = new AspectranProfileModel();
        model.setName(attributes.getValue(NAME_ATTRIBUTE));
        return model;
    }

}
