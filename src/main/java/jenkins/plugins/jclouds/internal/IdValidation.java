/*
 * Copyright 2010-2016 Adrian Cole, Andrew Bayer, Fritz Elfert, Marat Mavlyutov, Monty Taylor, Vijay Kiran et. al.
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
package jenkins.plugins.jclouds.internal;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.util.FormValidation;
import java.util.Locale;
import java.util.function.Function;

/**
 * Checks an ID entered in a form against the IDs offered by a provider.
 */
public final class IdValidation {

    private IdValidation() {}

    /**
     * Checks an ID against the IDs of items offered by a provider.
     *
     * @param name The name of the ID in messages, e.g. "Location Id".
     * @param id The ID to check, not empty.
     * @param items The items offered by the provider, may be {@code null}.
     * @param idOf Returns the ID of an item.
     * @param <T> The type of the items.
     * @return OK if an item has exactly this ID, otherwise a warning suggesting the
     *         (alphabetically first) item, whose ID contains it, otherwise an error.
     */
    public static <T> FormValidation validate(
            final String name,
            final String id,
            @CheckForNull final Iterable<? extends T> items,
            final Function<? super T, String> idOf) {
        T similar = null;
        String similarId = null;
        if (null != items) {
            for (final T item : items) {
                final String itemId = idOf.apply(item);
                if (null == itemId) {
                    continue;
                }
                if (itemId.equals(id)) {
                    return FormValidation.ok(name + " is valid.");
                }
                if (itemId.contains(id) && (null == similarId || itemId.compareTo(similarId) < 0)) {
                    similar = item;
                    similarId = itemId;
                }
            }
        }
        if (null != similar) {
            return FormValidation.warning("Sorry cannot find the " + name.toLowerCase(Locale.ROOT) + ", Did you mean: "
                    + similarId + "?\n" + similar);
        }
        return FormValidation.error("Invalid " + name + ", please check the value and try again.");
    }
}
