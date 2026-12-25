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
package org.codelibs.fess.ds.atlassian;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/** Guards the setting examples which the data store screen of Fess offers to insert. */
public class SettingExampleTest {

    /** The default of app.encrypt.property.pattern of Fess. */
    private static final Pattern SECRET_KEY = Pattern.compile("(?i).*password|.*passphrase|.*key|.*token|.*secret");

    @Test
    public void test_examples() throws IOException {
        final Set<String> clearing = new TreeSet<>();
        final Matcher matcher =
                Pattern.compile("class=\"org\\.codelibs\\.fess\\.ds\\.atlassian\\.(\\w+)\"").matcher(read("/fess_ds++.xml"));
        int count = 0;
        while (matcher.find()) {
            final String dir = "/fess_ds_template/" + matcher.group(1) + "/";
            parse(dir + "parameters.txt")
                    .forEach((key, value) -> assertTrue(!SECRET_KEY.matcher(key).matches() || value.isEmpty(), "secret value: " + key));
            final Map<String, String> script = parse(dir + "script.txt");
            assertFalse(script.isEmpty(), dir);
            script.forEach((key, value) -> assertFalse(value.isEmpty(), "empty script: " + key));
            if (getClass().getResource(dir + "template.properties") != null) {
                assertEquals(Map.of("clearDefaultPermission", "true"), parse(dir + "template.properties"), dir);
                clearing.add(matcher.group(1));
            }
            count++;
        }
        assertTrue(count > 0, "no data store in fess_ds++.xml");
        // only where the permissions of the data config are added to synced ones
        assertEquals(Set.of(), clearing);
    }

    private Map<String, String> parse(final String path) throws IOException {
        final Map<String, String> map = new LinkedHashMap<>();
        for (final String line : read(path).split("\n")) {
            if (!line.isBlank()) {
                final int pos = line.indexOf('=');
                assertTrue(pos > 0, path + ": " + line);
                assertFalse(map.containsKey(line.substring(0, pos).trim()), path + ": duplicate " + line);
                map.put(line.substring(0, pos).trim(), line.substring(pos + 1).trim());
            }
        }
        return map;
    }

    private String read(final String path) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(path)) {
            assertNotNull(in, path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
