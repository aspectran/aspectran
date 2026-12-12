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
package com.aspectran.web.sse;

import com.aspectran.utils.Assert;
import com.aspectran.utils.StringifyContext;
import com.aspectran.web.support.http.MediaType;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;

/**
 * Lightweight, application-level helper for grouping {@link SseEmitter} instances
 * by an arbitrary key (such as a user ID, room ID, or topic) and safely sending
 * or broadcasting SSE events to those emitters.
 *
 * <p>This class is intentionally decoupled from {@code WebService} lifecycles and
 * heartbeat scheduling: the owning {@code WebService}'s internal registry handles
 * automatic emitter registration, idle heartbeats, and graceful shutdown draining,
 * while {@code SseEmitterGroup} focuses strictly on application-level grouping,
 * per-key concurrency limits, pre-serialized multi-target delivery, and partial
 * failure isolation.</p>
 *
 * <p>Completed, timed-out, or failed emitters are automatically removed from their
 * group via {@link SseEmitter#onCompletion(Runnable)}, and empty key buckets are
 * reclaimed immediately to prevent memory leaks.</p>
 *
 * <p>Created: 2026-12-12</p>
 * @param <K> the key type used to group emitters
 */
public class SseEmitterGroup<K> {

    private static final Logger logger = LoggerFactory.getLogger(SseEmitterGroup.class);

    /**
     * Policy applied when {@link #getMaxEmittersPerKey()} is exceeded for a key.
     */
    public enum OverflowPolicy {
        /** Reject the new emitter with an {@link IllegalStateException}. */
        REJECT,
        /** Complete and evict the oldest emitter for that key to accept the new one. */
        CLOSE_OLDEST
    }

    private final ConcurrentMap<K, KeyBucket> buckets = new ConcurrentHashMap<>();

    private final int maxEmittersPerKey;

    private final OverflowPolicy overflowPolicy;

    private volatile StringifyContext stringifyContext;

    /**
     * Creates a new {@code SseEmitterGroup} with unlimited emitters per key.
     */
    public SseEmitterGroup() {
        this(0, OverflowPolicy.REJECT);
    }

    /**
     * Creates a new {@code SseEmitterGroup} enforcing the given per-key limit
     * using {@link OverflowPolicy#REJECT}.
     * @param maxEmittersPerKey the maximum number of emitters per key (0 or negative for unlimited)
     */
    public SseEmitterGroup(int maxEmittersPerKey) {
        this(maxEmittersPerKey, OverflowPolicy.REJECT);
    }

    /**
     * Creates a new {@code SseEmitterGroup} enforcing the given per-key limit
     * and overflow policy.
     * @param maxEmittersPerKey the maximum number of emitters per key (0 or negative for unlimited)
     * @param overflowPolicy the overflow policy when the per-key limit is exceeded
     */
    public SseEmitterGroup(int maxEmittersPerKey, @NonNull OverflowPolicy overflowPolicy) {
        Assert.notNull(overflowPolicy, "overflowPolicy must not be null");
        this.maxEmittersPerKey = maxEmittersPerKey;
        this.overflowPolicy = overflowPolicy;
    }

    /**
     * Returns the maximum number of emitters allowed per key (0 or negative for unlimited).
     * @return the per-key emitter limit
     */
    public int getMaxEmittersPerKey() {
        return maxEmittersPerKey;
    }

    /**
     * Returns the overflow policy applied when {@link #getMaxEmittersPerKey()} is exceeded.
     * @return the overflow policy
     */
    @NonNull
    public OverflowPolicy getOverflowPolicy() {
        return overflowPolicy;
    }

    /**
     * Returns the optional {@link StringifyContext} used when serializing shared event frames.
     * @return the stringify context, or {@code null}
     */
    @Nullable
    public StringifyContext getStringifyContext() {
        return stringifyContext;
    }

    /**
     * Sets an optional {@link StringifyContext} used when building shared event frames
     * for {@link #send} and {@link #broadcast}.
     * @param stringifyContext the stringify context, or {@code null} for defaults
     */
    public void setStringifyContext(@Nullable StringifyContext stringifyContext) {
        this.stringifyContext = stringifyContext;
    }

    /**
     * Adds the given {@link SseEmitter} under the specified key and registers a
     * completion callback so it is automatically removed when closed.
     * <p>If the emitter has already completed, it is not added and is returned as is.</p>
     * @param key the group key
     * @param emitter the emitter to add
     * @return the added emitter
     * @throws IllegalStateException if {@link #getMaxEmittersPerKey()} is exceeded
     *      and the policy is {@link OverflowPolicy#REJECT}
     */
    @NonNull
    public SseEmitter add(@NonNull K key, @NonNull SseEmitter emitter) {
        Assert.notNull(key, "key must not be null");
        Assert.notNull(emitter, "emitter must not be null");
        if (emitter.isCompleted()) {
            return emitter;
        }

        SseEmitter evicted = null;
        boolean added = false;
        while (true) {
            KeyBucket bucket = buckets.computeIfAbsent(key, k -> new KeyBucket());
            boolean needRetry = false;
            synchronized (bucket) {
                if (bucket.retired) {
                    needRetry = true;
                } else if (!bucket.emitters.contains(emitter)) {
                    if (maxEmittersPerKey > 0 && bucket.emitters.size() >= maxEmittersPerKey) {
                        if (overflowPolicy == OverflowPolicy.REJECT) {
                            throw new IllegalStateException(
                                    "Maximum SSE emitters reached for key [" + key + "]: " + maxEmittersPerKey);
                        }
                        evicted = bucket.removeOldest();
                    }
                    bucket.emitters.add(emitter);
                    added = true;
                }
            }
            if (!needRetry) {
                break;
            }
        }

        if (evicted != null) {
            evicted.complete();
        }
        if (added) {
            emitter.onCompletion(() -> remove(key, emitter));
            if (emitter.isCompleted()) {
                remove(key, emitter);
            }
        }
        return emitter;
    }

    /**
     * Adds the given {@link SseEmitter} under the specified key and executes
     * the given initialization callback (such as loading initial state or sending
     * an initial event).
     * <p>If the initializer throws an exception or error before the controller can
     * return the emitter, the emitter is automatically removed from this group and
     * completed with that failure so no unattached emitter remains behind.</p>
     * @param <E> the exception type thrown by the initializer
     * @param key the group key
     * @param emitter the emitter to add
     * @param initializer the initialization callback to run after adding the emitter
     * @return the added emitter
     * @throws E if the initializer throws a checked exception
     */
    @NonNull
    public <E extends Exception> SseEmitter add(
            @NonNull K key,
            @NonNull SseEmitter emitter,
            @NonNull Initializer<E> initializer) throws E {
        Assert.notNull(initializer, "initializer must not be null");
        add(key, emitter);
        try {
            initializer.initialize(emitter);
            return emitter;
        } catch (RuntimeException | Error ex) {
            cleanupFailedInitialization(key, emitter, ex);
            throw ex;
        } catch (Exception ex) {
            cleanupFailedInitialization(key, emitter, ex);
            @SuppressWarnings("unchecked")
            E typed = (E) ex;
            throw typed;
        }
    }

    private void cleanupFailedInitialization(@NonNull K key, @NonNull SseEmitter emitter, @NonNull Throwable cause) {
        remove(key, emitter);
        emitter.completeWithError(cause);
    }

    /**
     * Removes the given {@link SseEmitter} from the specified key without completing it.
     * @param key the group key
     * @param emitter the emitter to remove
     * @return {@code true} if the emitter was present and removed; {@code false} otherwise
     */
    public boolean remove(@Nullable K key, @Nullable SseEmitter emitter) {
        if (key == null || emitter == null) {
            return false;
        }
        boolean[] removed = new boolean[1];
        buckets.computeIfPresent(key, (k, bucket) -> {
            synchronized (bucket) {
                if (bucket.emitters.remove(emitter)) {
                    removed[0] = true;
                }
                if (bucket.emitters.isEmpty()) {
                    bucket.retired = true;
                    return null;
                }
                return bucket;
            }
        });
        return removed[0];
    }

    /**
     * Returns the total number of emitters currently held across all keys.
     * @return the total number of emitters
     */
    public int size() {
        int total = 0;
        for (KeyBucket bucket : buckets.values()) {
            synchronized (bucket) {
                total += bucket.emitters.size();
            }
        }
        return total;
    }

    /**
     * Returns the number of emitters currently held for the given key.
     * @param key the group key
     * @return the number of emitters for that key
     */
    public int size(@Nullable K key) {
        if (key == null) {
            return 0;
        }
        KeyBucket bucket = buckets.get(key);
        if (bucket == null) {
            return 0;
        }
        synchronized (bucket) {
            return bucket.emitters.size();
        }
    }

    /**
     * Returns whether this group currently holds no emitters.
     * @return {@code true} if empty
     */
    public boolean isEmpty() {
        return buckets.isEmpty();
    }

    /**
     * Returns whether at least one emitter is currently associated with the given key.
     * @param key the group key
     * @return {@code true} if the key has active emitters
     */
    public boolean hasKey(@Nullable K key) {
        return size(key) > 0;
    }

    /**
     * Returns an unmodifiable snapshot of all keys currently present in this group.
     * @return a snapshot set of active keys
     */
    @NonNull
    public Set<K> getKeys() {
        return Set.copyOf(buckets.keySet());
    }

    /**
     * Returns an unmodifiable snapshot of all emitters across all keys.
     * @return a snapshot collection of emitters
     */
    @NonNull
    public Collection<SseEmitter> getEmitters() {
        List<SseEmitter> result = new ArrayList<>();
        for (KeyBucket bucket : buckets.values()) {
            synchronized (bucket) {
                result.addAll(bucket.emitters);
            }
        }
        return Collections.unmodifiableList(result);
    }

    /**
     * Returns an unmodifiable snapshot of the emitters associated with the given key.
     * @param key the group key
     * @return a snapshot collection of emitters for that key
     */
    @NonNull
    public Collection<SseEmitter> getEmitters(@Nullable K key) {
        if (key == null) {
            return Collections.emptyList();
        }
        KeyBucket bucket = buckets.get(key);
        if (bucket == null) {
            return Collections.emptyList();
        }
        synchronized (bucket) {
            return List.copyOf(bucket.emitters);
        }
    }

    /**
     * Sends a data payload to all emitters associated with the given key.
     * <p>The payload is serialized once and delivered to every target emitter.
     * Failure on one emitter does not abort delivery to the remaining emitters.</p>
     * @param key the group key
     * @param data the data payload
     * @return the number of emitters that received the event successfully
     */
    public int send(@NonNull K key, @NonNull Object data) {
        return send(key, data, null);
    }

    /**
     * Sends a data payload with a media type hint to all emitters associated
     * with the given key.
     * @param key the group key
     * @param data the data payload
     * @param mediaType the media type hint, or {@code null} for default handling
     * @return the number of emitters that received the event successfully
     */
    public int send(@NonNull K key, @NonNull Object data, @Nullable MediaType mediaType) {
        Assert.notNull(key, "key must not be null");
        Assert.notNull(data, "data must not be null");
        return send(key, builder -> builder.data(data, mediaType));
    }

    /**
     * Sends an SSE event built by the given customizer to all emitters associated
     * with the given key.
     * <p>The event builder is evaluated once to produce a shared UTF-8 frame buffer.</p>
     * @param key the group key
     * @param eventConsumer customizer that populates the {@link SseEventBuilder}
     * @return the number of emitters that received the event successfully
     */
    public int send(@NonNull K key, @NonNull Consumer<SseEventBuilder> eventConsumer) {
        Assert.notNull(key, "key must not be null");
        Assert.notNull(eventConsumer, "eventConsumer must not be null");
        Collection<SseEmitter> targets = getEmitters(key);
        if (targets.isEmpty()) {
            return 0;
        }
        byte[] frame = buildFrame(eventConsumer);
        return deliverToTargets(targets, frame);
    }

    /**
     * Sends a pre-encoded SSE event frame to all emitters associated with the given key.
     * @param key the group key
     * @param frame the pre-encoded SSE frame bytes
     * @return the number of emitters that received the event successfully
     */
    public int send(@NonNull K key, byte @NonNull [] frame) {
        Assert.notNull(key, "key must not be null");
        Assert.notNull(frame, "frame must not be null");
        Collection<SseEmitter> targets = getEmitters(key);
        return deliverToTargets(targets, frame);
    }

    /**
     * Broadcasts a data payload to all emitters across all keys.
     * @param data the data payload
     * @return the number of emitters that received the event successfully
     */
    public int broadcast(@NonNull Object data) {
        return broadcast(data, null);
    }

    /**
     * Broadcasts a data payload with a media type hint to all emitters across all keys.
     * @param data the data payload
     * @param mediaType the media type hint, or {@code null} for default handling
     * @return the number of emitters that received the event successfully
     */
    public int broadcast(@NonNull Object data, @Nullable MediaType mediaType) {
        Assert.notNull(data, "data must not be null");
        return broadcast(builder -> builder.data(data, mediaType));
    }

    /**
     * Broadcasts an SSE event built by the given customizer to all emitters across all keys.
     * <p>The event builder is evaluated once to produce a shared UTF-8 frame buffer.</p>
     * @param eventConsumer customizer that populates the {@link SseEventBuilder}
     * @return the number of emitters that received the event successfully
     */
    public int broadcast(@NonNull Consumer<SseEventBuilder> eventConsumer) {
        Assert.notNull(eventConsumer, "eventConsumer must not be null");
        Collection<SseEmitter> targets = getEmitters();
        if (targets.isEmpty()) {
            return 0;
        }
        byte[] frame = buildFrame(eventConsumer);
        return deliverToTargets(targets, frame);
    }

    /**
     * Broadcasts a pre-encoded SSE event frame to all emitters across all keys.
     * @param frame the pre-encoded SSE frame bytes
     * @return the number of emitters that received the event successfully
     */
    public int broadcast(byte @NonNull [] frame) {
        Assert.notNull(frame, "frame must not be null");
        Collection<SseEmitter> targets = getEmitters();
        return deliverToTargets(targets, frame);
    }

    /**
     * Completes and removes all emitters associated with the given key.
     * @param key the group key
     */
    public void complete(@NonNull K key) {
        Assert.notNull(key, "key must not be null");
        KeyBucket bucket = buckets.remove(key);
        if (bucket == null) {
            return;
        }
        List<SseEmitter> toComplete;
        synchronized (bucket) {
            bucket.retired = true;
            if (bucket.emitters.isEmpty()) {
                return;
            }
            toComplete = new ArrayList<>(bucket.emitters);
            bucket.emitters.clear();
        }
        completeEmitters(toComplete);
    }

    /**
     * Completes and removes all emitters across all keys in this group.
     */
    public void completeAll() {
        List<K> keys = new ArrayList<>(buckets.keySet());
        for (K key : keys) {
            complete(key);
        }
    }

    /**
     * Creates a new {@link SseEventBuilder} configured with this group's
     * {@link StringifyContext}, if any.
     * @return a new {@link SseEventBuilder}
     */
    @NonNull
    public SseEventBuilder createEventBuilder() {
        return new DefaultSseEventBuilder(stringifyContext);
    }

    private byte @NonNull [] buildFrame(@NonNull Consumer<SseEventBuilder> eventConsumer) {
        SseEventBuilder builder = createEventBuilder();
        eventConsumer.accept(builder);
        return builder.build();
    }

    private int deliverToTargets(Collection<SseEmitter> targets, byte @NonNull [] frame) {
        if (frame.length == 0 || targets.isEmpty()) {
            return 0;
        }
        int sent = 0;
        for (SseEmitter emitter : targets) {
            if (emitter.isCompleted()) {
                continue;
            }
            try {
                emitter.send(frame);
                sent++;
            } catch (IOException | IllegalStateException e) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Failed to deliver SSE event to emitter {}: {}", emitter, e.getMessage());
                }
            }
        }
        return sent;
    }

    private void completeEmitters(@NonNull List<SseEmitter> emitters) {
        for (SseEmitter emitter : emitters) {
            try {
                emitter.complete();
            } catch (Exception e) {
                if (logger.isDebugEnabled()) {
                    logger.debug("Failed to complete SSE emitter {}: {}", emitter, e.getMessage());
                }
            }
        }
    }

    /**
     * Callback invoked immediately after adding an {@link SseEmitter} to initialize
     * state or send initial events safely.
     * @param <E> the exception type thrown by this initializer
     */
    @FunctionalInterface
    public interface Initializer<E extends Exception> {

        /**
         * Initializes the newly added {@link SseEmitter}.
         * @param emitter the added emitter
         * @throws E if initialization fails
         */
        void initialize(@NonNull SseEmitter emitter) throws E;

    }

    private static final class KeyBucket {

        private final Set<SseEmitter> emitters = new LinkedHashSet<>();

        private boolean retired;

        @Nullable
        private SseEmitter removeOldest() {
            Iterator<SseEmitter> it = emitters.iterator();
            if (!it.hasNext()) {
                return null;
            }
            SseEmitter oldest = it.next();
            it.remove();
            return oldest;
        }

    }

}
