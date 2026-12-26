package io.nevis.search.text;

import java.util.List;
import java.util.Locale;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

public final class TextTokens {
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    public static final Pattern WHITESPACE = Pattern.compile("[\\p{javaWhitespace}\\p{Z}]+");

    private TextTokens() {}

    public static boolean hasWord(String text) {
        return WORD.matcher(text).find();
    }

    public static List<String> words(String text) {
        return WORD.matcher(text.toLowerCase(Locale.ROOT)).results().map(MatchResult::group).toList();
    }
}
