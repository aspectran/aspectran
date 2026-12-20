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
package com.aspectran.jpa.auditing;

import com.aspectran.utils.Assert;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Field;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handler that inspects entity fields annotated with {@link CreatedDate},
 * {@link LastModifiedDate}, {@link CreatedBy}, and {@link LastModifiedBy}
 * and populates them on entity creation and modification.
 */
public class AuditingHandler {

    private static final DateTimeProvider DEFAULT_DATE_TIME_PROVIDER = () -> Optional.of(Instant.now());

    private final Map<Class<?>, AuditingMetadata> metadataCache = new ConcurrentHashMap<>();

    @Nullable
    private AuditorAware<?> auditorAware;

    private DateTimeProvider dateTimeProvider = DEFAULT_DATE_TIME_PROVIDER;

    private boolean modifyOnCreation = true;

    /**
     * Returns the configured {@link AuditorAware}, if any.
     * @return the auditor aware strategy, or {@code null}
     */
    @Nullable
    public AuditorAware<?> getAuditorAware() {
        return auditorAware;
    }

    /**
     * Sets the {@link AuditorAware} strategy used to resolve the current principal.
     * @param auditorAware the auditor aware strategy
     */
    public void setAuditorAware(@Nullable AuditorAware<?> auditorAware) {
        this.auditorAware = auditorAware;
    }

    /**
     * Returns the {@link DateTimeProvider} used to obtain current timestamps.
     * @return the date time provider
     */
    public DateTimeProvider getDateTimeProvider() {
        return dateTimeProvider;
    }

    /**
     * Sets the {@link DateTimeProvider} used to obtain current timestamps.
     * @param dateTimeProvider the date time provider
     */
    public void setDateTimeProvider(@NonNull DateTimeProvider dateTimeProvider) {
        Assert.notNull(dateTimeProvider, "dateTimeProvider must not be null");
        this.dateTimeProvider = dateTimeProvider;
    }

    /**
     * Returns whether {@link LastModifiedDate} and {@link LastModifiedBy} fields
     * are also populated on initial entity creation.
     * @return {@code true} if populated on creation (default), {@code false} otherwise
     */
    public boolean isModifyOnCreation() {
        return modifyOnCreation;
    }

    /**
     * Sets whether {@link LastModifiedDate} and {@link LastModifiedBy} fields
     * should also be populated on initial entity creation.
     * @param modifyOnCreation {@code true} to populate on creation, {@code false} otherwise
     */
    public void setModifyOnCreation(boolean modifyOnCreation) {
        this.modifyOnCreation = modifyOnCreation;
    }

    /**
     * Populates creation (and optionally modification) auditing fields on the given entity.
     * @param entity the entity being persisted
     */
    public void markCreated(@NonNull Object entity) {
        Assert.notNull(entity, "entity must not be null");
        AuditingMetadata metadata = getMetadata(entity.getClass());
        if (!metadata.hasAuditingFields()) {
            return;
        }
        touch(entity, metadata, true);
    }

    /**
     * Populates modification auditing fields on the given entity.
     * @param entity the entity being updated
     */
    public void markModified(@NonNull Object entity) {
        Assert.notNull(entity, "entity must not be null");
        AuditingMetadata metadata = getMetadata(entity.getClass());
        if (!metadata.hasAuditingFields()) {
            return;
        }
        touch(entity, metadata, false);
    }

    private void touch(@NonNull Object entity, @NonNull AuditingMetadata metadata, boolean isNew) {
        if (metadata.hasDateFields(isNew, modifyOnCreation)) {
            TemporalAccessor now = dateTimeProvider.getNow().orElse(null);
            if (now != null) {
                if (isNew) {
                    setDateFields(entity, metadata.createdDateFields, now, true);
                    if (modifyOnCreation) {
                        setDateFields(entity, metadata.lastModifiedDateFields, now, false);
                    }
                } else {
                    setDateFields(entity, metadata.lastModifiedDateFields, now, false);
                }
            }
        }

        if (auditorAware != null && metadata.hasAuditorFields(isNew, modifyOnCreation)) {
            Object auditor = auditorAware.getCurrentAuditor().orElse(null);
            if (auditor != null) {
                if (isNew) {
                    setAuditorFields(entity, metadata.createdByFields, auditor, true);
                    if (modifyOnCreation) {
                        setAuditorFields(entity, metadata.lastModifiedByFields, auditor, false);
                    }
                } else {
                    setAuditorFields(entity, metadata.lastModifiedByFields, auditor, false);
                }
            }
        }
    }

    private void setDateFields(@NonNull Object entity, @NonNull List<Field> fields,
                               @NonNull TemporalAccessor now, boolean onlyIfUnset) {
        for (Field field : fields) {
            try {
                if (onlyIfUnset && isFieldAlreadyPopulated(entity, field)) {
                    continue;
                }
                Object converted = convertTemporalValue(now, field.getType());
                if (converted != null) {
                    field.set(entity, converted);
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Failed to set auditing date field '" + field.getName() +
                        "' on " + entity.getClass().getName(), e);
            }
        }
    }

    private void setAuditorFields(@NonNull Object entity, @NonNull List<Field> fields,
                                  @NonNull Object auditor, boolean onlyIfUnset) {
        for (Field field : fields) {
            try {
                if (onlyIfUnset && isFieldAlreadyPopulated(entity, field)) {
                    continue;
                }
                if (field.getType().isInstance(auditor)) {
                    field.set(entity, auditor);
                } else if (field.getType() == String.class) {
                    field.set(entity, auditor.toString());
                }
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Failed to set auditing principal field '" + field.getName() +
                        "' on " + entity.getClass().getName(), e);
            }
        }
    }

    private static boolean isFieldAlreadyPopulated(@NonNull Object entity, @NonNull Field field)
            throws IllegalAccessException {
        Object value = field.get(entity);
        if (value == null) {
            return false;
        }
        if (field.getType().isPrimitive() && value instanceof Number num) {
            return num.longValue() != 0L;
        }
        return true;
    }

    @Nullable
    private static Object convertTemporalValue(@NonNull TemporalAccessor now, @NonNull Class<?> targetType) {
        if (targetType.isInstance(now)) {
            return now;
        }
        Instant instant = toInstant(now);
        if (targetType == Instant.class) {
            return instant;
        }
        if (targetType == LocalDateTime.class) {
            return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
        }
        if (targetType == LocalDate.class) {
            return LocalDate.ofInstant(instant, ZoneId.systemDefault());
        }
        if (targetType == LocalTime.class) {
            return LocalTime.ofInstant(instant, ZoneId.systemDefault());
        }
        if (targetType == OffsetDateTime.class) {
            return OffsetDateTime.ofInstant(instant, ZoneId.systemDefault());
        }
        if (targetType == ZonedDateTime.class) {
            return ZonedDateTime.ofInstant(instant, ZoneId.systemDefault());
        }
        if (targetType == Date.class) {
            return Date.from(instant);
        }
        if (targetType == Timestamp.class) {
            return Timestamp.from(instant);
        }
        if (targetType == java.sql.Date.class) {
            return new java.sql.Date(instant.toEpochMilli());
        }
        if (targetType == Long.class || targetType == long.class) {
            return instant.toEpochMilli();
        }
        throw new IllegalStateException("Unsupported auditing temporal field type: " + targetType.getName());
    }

    private static @NonNull Instant toInstant(@NonNull TemporalAccessor temporal) {
        if (temporal instanceof Instant instant) {
            return instant;
        }
        if (temporal instanceof ZonedDateTime zdt) {
            return zdt.toInstant();
        }
        if (temporal instanceof OffsetDateTime odt) {
            return odt.toInstant();
        }
        if (temporal instanceof LocalDateTime ldt) {
            return ldt.atZone(ZoneId.systemDefault()).toInstant();
        }
        if (temporal instanceof LocalDate ld) {
            return ld.atStartOfDay(ZoneId.systemDefault()).toInstant();
        }
        return Instant.from(temporal);
    }

    private @NonNull AuditingMetadata getMetadata(@NonNull Class<?> entityClass) {
        return metadataCache.computeIfAbsent(entityClass, AuditingMetadata::scan);
    }

    private static final class AuditingMetadata {

        private final List<Field> createdDateFields;
        private final List<Field> lastModifiedDateFields;
        private final List<Field> createdByFields;
        private final List<Field> lastModifiedByFields;

        private AuditingMetadata(List<Field> createdDateFields,
                                 List<Field> lastModifiedDateFields,
                                 List<Field> createdByFields,
                                 List<Field> lastModifiedByFields) {
            this.createdDateFields = createdDateFields;
            this.lastModifiedDateFields = lastModifiedDateFields;
            this.createdByFields = createdByFields;
            this.lastModifiedByFields = lastModifiedByFields;
        }

        static @NonNull AuditingMetadata scan(@NonNull Class<?> entityClass) {
            List<Field> createdDates = new ArrayList<>();
            List<Field> modifiedDates = new ArrayList<>();
            List<Field> createdBys = new ArrayList<>();
            List<Field> modifiedBys = new ArrayList<>();

            Class<?> current = entityClass;
            while (current != null && current != Object.class) {
                for (Field field : current.getDeclaredFields()) {
                    if (field.isAnnotationPresent(CreatedDate.class)) {
                        field.setAccessible(true);
                        createdDates.add(field);
                    }
                    if (field.isAnnotationPresent(LastModifiedDate.class)) {
                        field.setAccessible(true);
                        modifiedDates.add(field);
                    }
                    if (field.isAnnotationPresent(CreatedBy.class)) {
                        field.setAccessible(true);
                        createdBys.add(field);
                    }
                    if (field.isAnnotationPresent(LastModifiedBy.class)) {
                        field.setAccessible(true);
                        modifiedBys.add(field);
                    }
                }
                current = current.getSuperclass();
            }
            return new AuditingMetadata(createdDates, modifiedDates, createdBys, modifiedBys);
        }

        boolean hasAuditingFields() {
            return (!createdDateFields.isEmpty() || !lastModifiedDateFields.isEmpty() ||
                    !createdByFields.isEmpty() || !lastModifiedByFields.isEmpty());
        }

        boolean hasDateFields(boolean isNew, boolean modifyOnCreation) {
            if (isNew) {
                return (!createdDateFields.isEmpty() || (modifyOnCreation && !lastModifiedDateFields.isEmpty()));
            }
            return !lastModifiedDateFields.isEmpty();
        }

        boolean hasAuditorFields(boolean isNew, boolean modifyOnCreation) {
            if (isNew) {
                return (!createdByFields.isEmpty() || (modifyOnCreation && !lastModifiedByFields.isEmpty()));
            }
            return !lastModifiedByFields.isEmpty();
        }

    }

}
