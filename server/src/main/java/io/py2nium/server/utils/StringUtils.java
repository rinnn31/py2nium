/*
* Apache 2.0 License
*
* Licensed under the Apache License, Version 2.0 (the "License");
* you may not use this file except in compliance with the License.
* You may obtain a copy of the License at
*
*   http://www.apache.org/licenses/LICENSE-2.0
*
* Unless required by applicable law or agreed to in writing, software
* distributed under the License is distributed on an "AS IS" BASIS,
* WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
* See the License for the specific language governing permissions and
* limitations under the License.
*/


package io.py2nium.server.utils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

public class StringUtils {
    private static final int DEFAULT_BUFFER_SIZE = 1024 * 8;
    private static final int EOF = -1;

    public static boolean isNullOrEmpty(String str) {
        return str == null || str.trim().isEmpty();
    }

    public static String trim(String str, char character) {
        if (str == null) {
            return null;
        }
        int len = str.length();
        int start = 0;
        while (start < len && str.charAt(start) == character) {
            start++;
        }
        int end = len;
        while (end > start && str.charAt(end - 1) == character) {
            end--;
        }
        return (start == 0 && end == len) ? str : str.substring(start, end);
    }

    public static String charSequenceToString(CharSequence seq) {
        return seq == null ? "" : seq.toString();
    }

    private static boolean isInvalidXmlChar(char ch) {
        // http://www.w3.org/TR/xml11/#charsets
        return (ch >= 0x1 && ch <= 0x8)
                || (ch >= 0xB && ch <= 0xC)
                || (ch >= 0xE && ch <= 0x1F)
                || (ch >= 0x7F && ch <= 0x84)
                || (ch >= 0x86 && ch <= 0x9F)
                || (ch >= 0xFDD0 && ch <= 0xFDDF);
    }

    public static String stripInvalidXMLChars(String cs, char replacement) {
        if (cs == null) {
            return "";
        }
        int len = cs.length();
        if (len == 0) {
            return cs;
        }
        for (int i = 0; i < len; i++) {
            char ch = cs.charAt(i);
            if (isInvalidXmlChar(ch)) {
                StringBuilder ret = new StringBuilder(len);
                ret.append(cs, 0, i);
                ret.append(replacement);
                for (int j = i + 1; j < len; j++) {
                    char c = cs.charAt(j);
                    ret.append(isInvalidXmlChar(c) ? replacement : c);
                }
                return ret.toString();
            }
        }
        return cs;
    }

    public static byte[] inputStreamToByteArray(InputStream input) throws IOException {
        try (ByteArrayOutputStream result = new ByteArrayOutputStream(16384)) {
            byte[] buffer = new byte[DEFAULT_BUFFER_SIZE];
            int length;
            while ((length = input.read(buffer)) != EOF) {
                result.write(buffer, 0, length);
            }
            return result.toByteArray();
        }
    }
}
