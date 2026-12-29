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
package org.codelibs.fess.ds.atlassian.api;

import org.codelibs.fess.exception.DataStoreException;

/**
 * A request which may succeed another time: it failed on the way, or the server could not answer it.
 * Nothing is known about what was asked for, so a crawl which decides permissions by the answer fails.
 * It is deliberately not an {@link org.codelibs.fess.ds.atlassian.AtlassianDataStoreException}, which
 * stands for an answer that cannot be read.
 */
public class TransientAccessException extends DataStoreException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message the message
     * @param cause the cause
     */
    public TransientAccessException(final String message, final Throwable cause) {
        super(message, cause);
    }

    /**
     * Creates the exception.
     *
     * @param message the message
     */
    public TransientAccessException(final String message) {
        super(message);
    }
}
