/*
 * Copyright 2012-2025 CodeLibs Project and the Others.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 * either express or implied. See the License for the specific language
 * governing permissions and limitations under the License.
 */
package org.codelibs.fess.ds.atlassian.permission;

import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

import org.codelibs.core.exception.InterruptedRuntimeException;
import org.codelibs.fess.ds.atlassian.AtlassianDataStoreException;

/**
 * Remembers what was read during one crawl. A failure is remembered as well, so that what cannot be
 * read is asked for only once.
 *
 * @param <K> the key type
 * @param <V> the value type
 */
public class Memo<K, V> {

    private final Map<K, FutureTask<V>> tasks = new ConcurrentHashMap<>();

    /** Creates an empty memo. */
    public Memo() {
    }

    /**
     * Returns the value of a key, loading it on the first request.
     *
     * @param key the key
     * @param loader reads the value
     * @return the value
     */
    public V get(final K key, final Callable<V> loader) {
        final FutureTask<V> task = tasks.computeIfAbsent(key, k -> new FutureTask<>(loader));
        // does nothing when the task has already run or is running on another thread
        task.run();
        try {
            return task.get();
        } catch (final InterruptedException e) {
            throw new InterruptedRuntimeException(e);
        } catch (final ExecutionException e) {
            if (e.getCause() instanceof final RuntimeException cause) {
                throw cause;
            }
            throw new AtlassianDataStoreException(e.getCause());
        }
    }
}
