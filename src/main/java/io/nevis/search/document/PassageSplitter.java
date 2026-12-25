package io.nevis.search.document;

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static io.nevis.search.text.TextTokens.WHITESPACE;
import static java.nio.charset.StandardCharsets.UTF_8;

@Component
class PassageSplitter {
    private static final Logger log = LoggerFactory.getLogger(PassageSplitter.class);

    record Part(String text, boolean opening) {}
    private static final Pattern BLOCK = Pattern.compile("(?m)(?:\\r?\\n[ \\t]*){2,}|(?=^#{1,6}[ \\t])");
    private static final Pattern LABEL = Pattern.compile(
            "(?:^|(?<=[.!?])[ \\t]+|\\r?\\n[ \\t]*)([A-Z][a-z]+(?:[ \\t]+[A-Za-z][a-z]+){1,4}[.:])(?=\\s+\\S)");
    private static final int MIN_INLINE_LABEL_OFFSET = 70;
    private static final int MAX_LABEL_WORDS = 4;
    private static final String LIMIT_MESSAGE = "Maximum %d %s";

    private final HuggingFaceTokenizer tokenizer;
    private final int maxBytes;
    private final PassageProperties settings;

    PassageSplitter(HuggingFaceTokenizer tokenizer, PassageProperties settings,
                    @Value("${nevis.max-content-bytes}")
                    int maxBytes) {
        if (maxBytes < 1) throw new IllegalArgumentException("Invalid content byte limit");
        this.settings = settings;
        this.tokenizer = tokenizer;
        this.maxBytes = maxBytes;
    }

    List<Part> split(String text) {
        if (text.getBytes(UTF_8).length > maxBytes) throw new ContentTooLargeException("Content byte limit exceeded");
        int tokens = count(text);
        log.trace("Splitting document tokens={}", tokens);
        if (tokens > settings.maxTokens()) {
            throw new ContentTooLargeException(LIMIT_MESSAGE.formatted(settings.maxTokens(), "content tokens"));
        }
        List<Part> parts = new ArrayList<>();
        // A short label wrapped one word per line should keep a single source span.
        if (!text.isBlank() && text.indexOf('\n') >= 0 && shortLabel(text.strip())
                && text.lines().filter(line -> !line.isBlank()).allMatch(line -> line.strip().matches("\\S+"))) {
            windows(text.strip(), parts);
            return parts;
        }
        for (String raw : BLOCK.split(text)) {
            String block = raw.strip();
            int start = 0;
            if (block.indexOf('\n') >= 0 || count(block) > settings.windowTokens()) {
                var labels = LABEL.matcher(block);
                while (labels.find()) {
                    int next = labels.start(1);
                    if (next > 0 && (labels.group().indexOf('\n') >= 0 || next - start >= MIN_INLINE_LABEL_OFFSET)) {
                        windows(block.substring(start, next).strip(), parts);
                        start = next;
                    }
                }
            }
            windows(block.substring(start).strip(), parts);
        }
        if (parts.isEmpty()) throw new IllegalArgumentException();
        return parts;
    }

    static boolean shortLabel(String text) {
        return WHITESPACE.split(text, MAX_LABEL_WORDS + 1).length <= MAX_LABEL_WORDS;
    }

    private int count(String text) {
        return tokenizer.encode(text, false, false).getIds().length;
    }

    private void windows(String text, List<Part> parts) {
        if (text.isEmpty()) return;
        var offsets = tokenizer.encode(text, false, false).getCharTokenSpans();
        // Tokenizer spans count Unicode code points. String indexes count UTF-16 units.
        for (int start = 0; start < offsets.length;) {
            int stop = Math.min(start + settings.windowTokens(), offsets.length);
            if (stop < offsets.length) {
                for (int i = stop - 1; i >= stop - settings.boundaryLookback(); i--) {
                    int end = text.offsetByCodePoints(0, offsets[i].getEnd());
                    if (end > 0 && ".!?\n".indexOf(text.charAt(end - 1)) >= 0) {
                        stop = i + 1;
                        break;
                    }
                }
            }
            int begin = text.offsetByCodePoints(0, offsets[start].getStart());
            int end = text.offsetByCodePoints(0, offsets[stop - 1].getEnd());
            String source = text.substring(begin, end).strip();
            if (!source.isEmpty()) parts.add(new Part(source, start == 0));
            if (parts.size() > settings.maxPassages()) {
                throw new ContentTooLargeException(LIMIT_MESSAGE.formatted(settings.maxPassages(), "passages"));
            }
            if (stop == offsets.length) break;
            start = stop - settings.overlapTokens();
        }
    }

    String heading(String text) {
        String clean = text.replaceFirst("^[# ]+", "");
        String first = clean.split("[\\n:;.!?]|\\s+[—–-]\\s+", 2)[0].strip();
        // A short first line can be the issuer. Retain the following label as context.
        int lineBreak = clean.indexOf('\n');
        if (lineBreak >= 0 && lineBreak <= first.length() + 1 && shortLabel(first)) {
            first = String.join(" ", clean.lines().filter(line -> !line.isBlank()).limit(2).map(String::strip).toList());
        }
        String heading = firstWords(first.isEmpty() ? clean : first);
        heading = heading.replaceFirst("\\s+\\d[\\d,./-]*\\b.*$", "");
        if (!heading.contains(" ") && WHITESPACE.matcher(text.strip()).find()) heading = firstWords(text);
        var spans = tokenizer.encode(heading, false, false).getCharTokenSpans();
        if (spans.length <= settings.headingTokens()) return heading;
        return heading.substring(0, heading.offsetByCodePoints(0, spans[settings.headingTokens() - 1].getEnd()));
    }

    private String firstWords(String text) {
        return String.join(" ", WHITESPACE.splitAsStream(text).limit(settings.headingWords()).toList());
    }
}
