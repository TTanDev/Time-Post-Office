package com.unseenletter.util;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 极简 CBOR 解码器，只覆盖 WebAuthn 用到的类型：
 * 无符号/负整数、字节串、文本、数组、映射、布尔与 null。
 * 不追求完整实现，只为解析 attestationObject 与 COSE 公钥。
 */
public final class Cbor {

    private static final int MAX_DEPTH = 16;
    private static final int MAX_COLLECTION_SIZE = 64;

    private final byte[] data;
    private int pos;

    private Cbor(byte[] data) {
        this.data = data;
    }

    public static Object decode(byte[] data) {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("CBOR data is empty");
        }
        Cbor reader = new Cbor(data);
        return reader.readItem(0);
    }

    private Object readItem(int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("CBOR nesting too deep");
        }
        int initial = readByte();
        int major = initial >> 5;
        int additional = initial & 0x1F;
        switch (major) {
            case 0:
                return readLength(additional);
            case 1:
                return -1L - readLength(additional);
            case 2:
                return readBytes(checkByteLength(readLength(additional)));
            case 3:
                return new String(readBytes(checkByteLength(readLength(additional))), StandardCharsets.UTF_8);
            case 4: {
                int size = checkCollectionSize(readLength(additional));
                Object[] array = new Object[size];
                for (int i = 0; i < size; i++) {
                    array[i] = readItem(depth + 1);
                }
                return array;
            }
            case 5: {
                int size = checkCollectionSize(readLength(additional));
                Map<Object, Object> map = new LinkedHashMap<>();
                for (int i = 0; i < size; i++) {
                    Object key = readItem(depth + 1);
                    Object value = readItem(depth + 1);
                    map.put(key, value);
                }
                return map;
            }
            case 7:
                if (additional == 20) return Boolean.FALSE;
                if (additional == 21) return Boolean.TRUE;
                if (additional == 22) return null;
                return null;
            default:
                throw new IllegalArgumentException("Unsupported CBOR major type: " + major);
        }
    }

    private int checkByteLength(long length) {
        int remaining = data.length - pos;
        if (length < 0 || length > remaining) {
            throw new IllegalArgumentException("CBOR byte length out of bounds: " + length);
        }
        return (int) length;
    }

    private int checkCollectionSize(long size) {
        int remaining = data.length - pos;
        if (size < 0 || size > MAX_COLLECTION_SIZE || size > remaining) {
            throw new IllegalArgumentException("CBOR collection size out of bounds: " + size);
        }
        return (int) size;
    }

    private long readLength(int additional) {
        if (additional < 24) {
            return additional;
        }
        switch (additional) {
            case 24:
                return readByte() & 0xFFL;
            case 25:
                return ((readByte() & 0xFFL) << 8) | (readByte() & 0xFFL);
            case 26:
                return ((long) (readByte() & 0xFF) << 24) | ((readByte() & 0xFFL) << 16)
                        | ((readByte() & 0xFFL) << 8) | (readByte() & 0xFFL);
            case 27: {
                long value = 0;
                for (int i = 0; i < 8; i++) {
                    value = (value << 8) | (readByte() & 0xFFL);
                }
                return value;
            }
            default:
                throw new IllegalArgumentException("Unsupported CBOR length: " + additional);
        }
    }

    private byte[] readBytes(int length) {
        if (length < 0 || length > data.length - pos) {
            throw new IllegalArgumentException("CBOR truncated");
        }
        byte[] out = new byte[length];
        System.arraycopy(data, pos, out, 0, length);
        pos += length;
        return out;
    }

    private int readByte() {
        if (pos >= data.length) {
            throw new IllegalArgumentException("CBOR truncated");
        }
        return data[pos++] & 0xFF;
    }
}
