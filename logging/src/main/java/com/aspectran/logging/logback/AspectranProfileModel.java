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

import ch.qos.logback.core.model.Model;
import org.jspecify.annotations.NonNull;

import java.io.Serial;
import java.util.Objects;

/**
 * Logback Joran {@link Model} representing an {@code <aspectranProfile name="...">} element.
 *
 * <p>Created: 2026-12-30</p>
 */
public class AspectranProfileModel extends Model {

    @Serial
    private static final long serialVersionUID = 1L;

    private String name;

    @Override
    @NonNull
    protected AspectranProfileModel makeNewInstance() {
        return new AspectranProfileModel();
    }

    @Override
    protected void mirror(@NonNull Model that) {
        super.mirror(that);
        if (that instanceof AspectranProfileModel thatProfile) {
            this.name = thatProfile.name;
        }
    }

    /**
     * Returns the profile name or expression configured on this element.
     * @return the profile expression
     */
    public String getName() {
        return name;
    }

    /**
     * Sets the profile name or expression for this element.
     * @param name the profile expression
     */
    public void setName(String name) {
        this.name = name;
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), name);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!super.equals(obj) || getClass() != obj.getClass()) {
            return false;
        }
        AspectranProfileModel other = (AspectranProfileModel)obj;
        return Objects.equals(name, other.name);
    }

}
