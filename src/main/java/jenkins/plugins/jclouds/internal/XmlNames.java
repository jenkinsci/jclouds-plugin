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

import hudson.Util;
import java.util.regex.Matcher;

/**
 * Helps copying clouds and templates via their XML, because their names are final.
 */
public final class XmlNames {

    private XmlNames() {}

    /**
     * Replaces the first {@code <name>} element of an object's XML.
     *
     * @param xml The XML of a cloud or template.
     * @param name The new name.
     * @return The XML with the new name, escaped for XML.
     */
    public static String withName(final String xml, final String name) {
        return xml.replaceFirst(
                "<name>.*?</name>", Matcher.quoteReplacement("<name>" + Util.xmlEscape(name) + "</name>"));
    }
}
