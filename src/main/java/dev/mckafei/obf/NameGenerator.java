package dev.mckafei.obf;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class NameGenerator {
    // One dictionary entry may span multiple characters.
    private static final String[] MOJIBAKE_TOKENS = uniqueTokens("""
            涓
            浜
            屼
            笁
            鍥
            涗
            簲
            竷
            鍏
            節
            鍗
            侀
            浂
            锟
            斤
            拷
            娑
            撴
            禍
            灞
            绗
            閸
            稐
            绨
            绔
            绡
            渚
            濞
            鎾
            鍋
            婊
            鑻
            娓
            鐏
            炵
            粭
            缁
            鐦
            妞
            绶
            绋
            鑼
            鐟
            绂
            闁
            洪
            柣
            闂
            悗
            閻
            弮
            閺
            傞
            幍
            欑
            捄
            濮
            濡
            瀵
            鐎
            规
            氨
            妫
            繗
            閼
            稿
            棗
            褰
            惔
            鎰
            秿
            閿
            本
            浼
            妗熷
            鎸囧
            浣犲
            彂湪
            殑鍦
            鏄庢
            暟鎹
            懜鎰
            粌闁
            搁弬
            忛崣
            悽绨
            柡鐭
            戠幆
            熷啓
            皟棩
            剁殑
            妤煎
            弬鐞
            撻柣
            楃弧
            瀣規
            槇缁
            甸弮
            婊冮
            捄灞
            垫粌
            稐閻
            熷湪
            涓浜
            屼笁
            鍥涗
            簲竷
            鍏節
            鍗侀
            浂锟
            涓浜屼笁
            鍥涗簲竷
            鍏節鍗侀
            """);

    static final String MOJIBAKE_ALPHABET = uniqueChars(String.join("", MOJIBAKE_TOKENS));
    private static final List<String> MOJIBAKE_TOKEN_LIST = List.of(MOJIBAKE_TOKENS);

    private static final String[] ASCII = {
            "a", "b", "c", "d", "e", "f", "g", "h",
            "i", "j", "k", "l", "m", "n", "o", "p"
    };
    private static final Set<String> JAVA_RESERVED_WORDS = Set.of(
            "_",
            "abstract",
            "assert",
            "boolean",
            "break",
            "byte",
            "case",
            "catch",
            "char",
            "class",
            "const",
            "continue",
            "default",
            "do",
            "double",
            "else",
            "enum",
            "exports",
            "extends",
            "final",
            "finally",
            "float",
            "for",
            "goto",
            "if",
            "implements",
            "import",
            "instanceof",
            "int",
            "interface",
            "long",
            "module",
            "native",
            "new",
            "non-sealed",
            "open",
            "opens",
            "package",
            "permits",
            "private",
            "protected",
            "provides",
            "public",
            "record",
            "requires",
            "return",
            "sealed",
            "short",
            "static",
            "strictfp",
            "super",
            "switch",
            "synchronized",
            "this",
            "throw",
            "throws",
            "to",
            "transient",
            "transitive",
            "true",
            "try",
            "uses",
            "var",
            "void",
            "volatile",
            "while",
            "with",
            "yield");

    private final String[] alphabet;
    private final boolean mojibakeMode;
    private final Set<String> usedClassNames = new HashSet<>();
    private final Set<String> usedMemberNames = new HashSet<>();
    private final Set<String> usedPackageNames = new HashSet<>();
    private long classCounter;
    private long memberCounter;
    private long packageCounter;

    NameGenerator(NameMode mode) {
        this.alphabet = mode == NameMode.MOJIBAKE ? MOJIBAKE_TOKENS : ASCII;
        this.mojibakeMode = mode == NameMode.MOJIBAKE;
    }

    static List<String> mojibakeTokens() {
        return MOJIBAKE_TOKEN_LIST;
    }

    String nextClassName() {
        return nextUnique(classCounter++, 2, 8, 0x6a09e667f3bcc909L, usedClassNames);
    }

    String nextMemberName() {
        return nextUnique(memberCounter++, 1, 9, 0xbb67ae8584caa73bL, usedMemberNames);
    }

    String nextPackageName() {
        return nextUnique(packageCounter++, 1, 4, 0x3c6ef372fe94f82bL, usedPackageNames);
    }

    private String nextUnique(long value, int minSegments, int maxSegments, long salt, Set<String> used) {
        for (int attempt = 0; attempt < 10_000; attempt++) {
            String candidate = encode(value + attempt * 0x9e3779b97f4a7c15L, minSegments, maxSegments, salt + attempt);
            if (!isReservedJavaWord(candidate) && used.add(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not create a unique obfuscated name.");
    }

    private boolean isReservedJavaWord(String value) {
        return !mojibakeMode && JAVA_RESERVED_WORDS.contains(value);
    }

    private String encode(long value, int minSegments, int maxSegments, long salt) {
        if (mojibakeMode) {
            return encodeArticleName(value, minSegments, maxSegments, salt);
        }
        return encodeShortName(value);
    }

    private String encodeShortName(long value) {
        int base = alphabet.length;
        StringBuilder out = new StringBuilder();
        long n = value;
        do {
            out.append(alphabet[(int) Math.floorMod(n, base)]);
            n = Math.floorDiv(n, base);
        } while (n > 0);
        return out.toString();
    }

    private String encodeArticleName(long value, int minSegments, int maxSegments, long salt) {
        StringBuilder out = new StringBuilder();
        long state = mix(value ^ salt ^ 0xd1b54a32d192ed03L);
        int span = Math.max(1, maxSegments - minSegments + 1);
        int segments = minSegments + Math.floorMod((int) (state >>> 33), span);
        int bias = (int) (state & 0x0f);
        if (bias == 0) {
            segments = minSegments;
        } else if (bias == 1) {
            segments = maxSegments;
        }

        for (int i = 0; i < segments; i++) {
            state = mix(state + i * 0x9e3779b97f4a7c15L + salt);
            out.append(alphabet[Math.floorMod((int) state, alphabet.length)]);
            if (((state >>> 29) & 7) == 0 && i + 1 < segments) {
                state = mix(state ^ 0x94d049bb133111ebL);
                out.append(MOJIBAKE_ALPHABET.charAt(Math.floorMod((int) state, MOJIBAKE_ALPHABET.length())));
            }
        }
        return out.toString();
    }

    private static String[] uniqueTokens(String text) {
        Set<String> seen = new LinkedHashSet<>();
        for (String line : text.split("\\R")) {
            String token = line.trim();
            if (!token.isEmpty()) {
                seen.add(token);
            }
        }
        return seen.toArray(String[]::new);
    }

    private static String uniqueChars(String text) {
        StringBuilder out = new StringBuilder(text.length());
        Set<Character> seen = new HashSet<>();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '/' || c == '.' || c == ';' || c == '[' || c == '|' || c == '丨') {
                continue;
            }
            if (seen.add(c)) {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static long mix(long state) {
        state ^= state >>> 12;
        state ^= state << 25;
        state ^= state >>> 27;
        return state * 0x2545f4914f6cdd1dL;
    }
}
