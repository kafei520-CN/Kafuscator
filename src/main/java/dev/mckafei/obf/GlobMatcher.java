package dev.mckafei.obf;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class GlobMatcher {
    private final List<Rule> rules;

    GlobMatcher(List<String> patterns) {
        this.rules = new ArrayList<>();
        for (String pattern : patterns) {
            if (!pattern.isBlank()) {
                rules.add(new Rule(pattern));
            }
        }
    }

    boolean matches(String internalName) {
        if (internalName == null) {
            return false;
        }
        for (Rule rule : rules) {
            if (rule.matches(internalName)) {
                return true;
            }
        }
        return false;
    }

    private static final class Rule {
        private final boolean simpleNameRule;
        private final String simpleName;
        private final Pattern internalPattern;

        Rule(String rawPattern) {
            String normalized = rawPattern.trim().replace('\\', '/').replace('.', '/');
            this.simpleNameRule = normalized.indexOf('/') < 0 && normalized.indexOf('*') < 0 && normalized.indexOf('?') < 0;
            this.simpleName = simpleNameRule ? normalized : null;
            this.internalPattern = simpleNameRule ? null : Pattern.compile(globToRegex(normalized));
        }

        boolean matches(String internalName) {
            if (simpleNameRule) {
                int slash = internalName.lastIndexOf('/');
                String simple = slash >= 0 ? internalName.substring(slash + 1) : internalName;
                return simple.equals(simpleName);
            }
            return internalPattern.matcher(internalName).matches();
        }

        private static String globToRegex(String glob) {
            StringBuilder out = new StringBuilder("^");
            for (int i = 0; i < glob.length(); i++) {
                char c = glob.charAt(i);
                if (c == '*') {
                    boolean doublestar = i + 1 < glob.length() && glob.charAt(i + 1) == '*';
                    if (doublestar) {
                        out.append(".*");
                        i++;
                    } else {
                        out.append("[^/]*");
                    }
                } else if (c == '?') {
                    out.append("[^/]");
                } else {
                    if ("\\.[]{}()+-^$|".indexOf(c) >= 0) {
                        out.append('\\');
                    }
                    out.append(c);
                }
            }
            out.append('$');
            return out.toString();
        }
    }
}

