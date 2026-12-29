package com.wjnocal.novelreader.online;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Android's JSONTokener accepts comments, duplicate keys and non-decimal integers.
 * Use one bounded grammar for signed & unsigned envelopes, rules and public API data.
 */
final class ComicWireJson {
    private static final Pattern NUMBER = Pattern.compile("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?");
    private final String input;
    private int pos;
    private int values;

    private ComicWireJson(byte[] data) throws IOException {
        if (data == null || data.length == 0 || data.length > (4 << 20))
            throw new IOException("漫画源 JSON 文件为空或过大");
        input = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
    }

    static Object read(byte[] bytes) throws IOException {
        ComicWireJson json = new ComicWireJson(bytes);
        try {
            Object value = json.value(0);
            json.space();
            if (json.pos != json.input.length()) throw json.error();
            return value;
        } catch (JSONException | IllegalArgumentException e) {
            throw json.error();
        }
    }

    private IOException error() {
        return new IOException("漫画源 JSON 格式错误（位置 " + pos + "）");
    }

    private void space() {
        while (pos < input.length() && " \t\r\n".indexOf(input.charAt(pos)) >= 0) pos++;
    }

    private boolean eat(char c) {
        space();
        if (pos == input.length() || input.charAt(pos) != c) return false;
        pos++;
        return true;
    }

    private Object value(int depth) throws IOException, JSONException {
        if (depth > 32 || ++values > 100_000) throw new IOException("漫画源 JSON 层级或条目过多");
        if (eat('{')) {
            JSONObject object = new JSONObject();
            if (eat('}')) return object;
            do {
                if (!eat('"')) throw error();
                String key = string();
                if (object.has(key)) throw new IOException("漫画源 JSON 含重复字段");
                if (!eat(':')) throw error();
                object.put(key, value(depth + 1));
            } while (eat(','));
            if (!eat('}')) throw error();
            return object;
        }
        if (eat('[')) {
            JSONArray array = new JSONArray();
            if (eat(']')) return array;
            do {
                array.put(value(depth + 1));
            } while (eat(','));
            if (!eat(']')) throw error();
            return array;
        }
        if (eat('"')) return string();
        int start = pos;
        while (pos < input.length() && " \t\r\n,]}".indexOf(input.charAt(pos)) < 0) pos++;
        if (pos - start > 64) throw error();
        String token = input.substring(start, pos);
        if (token.equals("null")) return JSONObject.NULL;
        if (token.equals("true")) return Boolean.TRUE;
        if (token.equals("false")) return Boolean.FALSE;
        if (!NUMBER.matcher(token).matches()) throw error();
        if (token.indexOf('.') < 0 && token.indexOf('e') < 0 && token.indexOf('E') < 0) {
            long n = Long.parseLong(token);
            if (n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE) return (int)n;
            return n;
        }
        double n = Double.parseDouble(token);
        if (Double.isInfinite(n) || Double.isNaN(n)) throw error();
        return n;
    }

    private String string() throws IOException {
        StringBuilder result = new StringBuilder();
        boolean highSurrogate = false;
        while (pos < input.length()) {
            char c = input.charAt(pos++);
            if (c == '"' && !highSurrogate) return result.toString();
            if (c < 0x20) throw error();
            if (c == '\\') {
                if (pos == input.length()) throw error();
                char code = input.charAt(pos++);
                int index = "\"\\/bfnrt".indexOf(code);
                if (index >= 0) c = "\"\\/\b\f\n\r\t".charAt(index);
                else if (code == 'u' && pos + 4 <= input.length()) {
                    c = 0;
                    for (int i = 0; i < 4; i++) {
                        char hex = input.charAt(pos++);
                        int digit = Character.digit(hex, 16);
                        if (digit < 0 || hex > 127) throw error();
                        c = (char)(c * 16 + digit);
                    }
                } else throw error();
            }
            if (highSurrogate != Character.isLowSurrogate(c)) throw error();
            highSurrogate = Character.isHighSurrogate(c);
            result.append(c);
        }
        throw error();
    }
}
