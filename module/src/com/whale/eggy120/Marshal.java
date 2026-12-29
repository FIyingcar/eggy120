package com.whale.eggy120;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** NeoX 魔改 Python 2.7 的 pyc（marshal 流）解析，与 tools/pycparse.py 等价。 */
final class Marshal {

    static final class CodeObj {
        int argcount, nlocals, stacksize, flags;
        byte[] code;
        int codeStart = -1;
        List<Object> consts;
        List<byte[]> names, varnames, freevars, cellvars;
        byte[] filename, name;
        int firstlineno;
        byte[] lnotab;
        int lnotabTypeStart = -1;
        int lnotabDataStart = -1;
        int lnotabLen = 0;
        int constsStart = -1, constsEnd = -1;
        /** 每个 const 在 pyc 缓冲区里的起始偏移（指向类型字节） */
        int[] constOffsets;
    }

    static final class TupleObj {
        final List<Object> items;
        final int start, end;
        /** 每个元素的起始偏移（在 pyc 缓冲区里的绝对偏移），可能为 null */
        int[] itemOffsets;

        TupleObj(List<Object> items, int start, int end) {
            this.items = items;
            this.start = start;
            this.end = end;
        }
    }

    private final byte[] d;
    private int p;
    private int depth;
    private final List<Object> refs = new ArrayList<>();

    private Marshal(byte[] d) {
        this.d = d;
    }

    static CodeObj parse(byte[] pyc) {
        Marshal m = new Marshal(pyc);
        Object o = m.read();
        return (CodeObj) o;
    }

    private int i32() {
        int v = (d[p] & 0xFF) | ((d[p + 1] & 0xFF) << 8) | ((d[p + 2] & 0xFF) << 16) | ((d[p + 3] & 0xFF) << 24);
        p += 4;
        return v;
    }

    private byte[] readBytes(int n) {
        byte[] v = new byte[n];
        System.arraycopy(d, p, v, 0, n);
        p += n;
        return v;
    }

    private Object read() {
        int tpos = p;
        int t = d[p++] & 0xFF;
        switch (t) {
            case 'c': {
                CodeObj co = new CodeObj();
                co.argcount = i32();
                co.nlocals = i32();
                co.stacksize = i32();
                co.flags = i32();
                depth++;
                int p0 = p;
                co.code = (byte[]) read();             // co.code
                co.codeStart = p0 + 5;                 // 's' + 4字节长度 之后
                int cstart = p;
                Object cobj = read();                  // co.consts
                co.consts = asList(cobj);
                if (cobj instanceof TupleObj) co.constOffsets = ((TupleObj) cobj).itemOffsets;
                int cend = p;
                if (depth == 1) {
                    co.constsStart = cstart;
                    co.constsEnd = cend;
                }
                co.names = asBytesList(read());
                co.varnames = asBytesList(read());
                co.freevars = asBytesList(read());
                co.cellvars = asBytesList(read());
                co.filename = (byte[]) read();
                co.name = (byte[]) read();
                co.firstlineno = i32();
                int lp = p;
                co.lnotab = (byte[]) read();
                co.lnotabTypeStart = lp;
                co.lnotabDataStart = lp + 5;
                co.lnotabLen = co.lnotab.length;
                depth--;
                return co;
            }
            case 's':
                return readBytes(i32());
            case 't': {
                byte[] v = readBytes(i32());
                refs.add(v);
                return v;
            }
            case 'u':
                return readBytes(i32());
            case 'i':
                return i32();
            case 'g': {
                long bits = 0;
                for (int i = 0; i < 8; i++) bits |= ((long) (d[p + i] & 0xFF)) << (8 * i);
                p += 8;
                return Double.longBitsToDouble(bits);
            }
            case 'f': {
                int bits = i32();
                return Float.intBitsToFloat(bits);
            }
            case 'l': {
                int n = i32();
                return readBytes(n * 2);
            }
            case 'I':
            case 'N':
            case '>':
                return null;
            case 'T':
                return Boolean.TRUE;
            case 'F':
                return Boolean.FALSE;
            case '(':
            case '[': {
                int n = i32();
                List<Object> items = new ArrayList<>(n);
                int[] offs = new int[n];
                for (int i = 0; i < n; i++) {
                    offs[i] = p;
                    items.add(read());
                }
                TupleObj to = new TupleObj(items, tpos, p);
                to.itemOffsets = offs;
                return to;
            }
            case '{': {
                int n = i32();
                LinkedHashMap<Object, Object> map = new LinkedHashMap<>();
                for (int i = 0; i < n; i++) {
                    Object k = read();
                    Object v = read();
                    map.put(k, v);
                }
                return map;
            }
            case 'R': {
                int idx = i32();
                return idx < refs.size() ? refs.get(idx) : null;
            }
            case 'r':
                return read();
            case 'L':
                p += 8;
                return null;
            default:
                throw new IllegalStateException("unknown marshal type " + (char) t + " at " + (tpos));
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object o) {
        if (o instanceof TupleObj) return ((TupleObj) o).items;
        if (o instanceof List) return (List<Object>) o;
        return new ArrayList<>();
    }

    @SuppressWarnings("unchecked")
    private static List<byte[]> asBytesList(Object o) {
        List<Object> src = asList(o);
        List<byte[]> out = new ArrayList<>(src.size());
        for (Object e : src) out.add((byte[]) e);
        return out;
    }
}
