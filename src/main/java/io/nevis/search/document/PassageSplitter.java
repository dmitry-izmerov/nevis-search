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
import static io.nevis.search.text.TextTokens.hasWord;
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
        if (!hasWord(text)) throw new IllegalArgumentException();
        List<Part> parts = new ArrayList<>();
        // A short label wrapped one word per line should keep a single source span.
        if (!text.isBlank() && text.indexOf('\n') >= 0 && shortLabel(text.strip())
                && text.lines().filter(line -> !line.isBlank()).allMatch(line -> line.strip().matches("\\S+"))) {
            windows(text.strip(), parts);
            return parts;
        }
        for (String raw : blocks(text)) {
            String block = raw.strip();
            if (block.indexOf('\n') >= 0 && count(block) > settings.windowTokens()) {
                block = splitLongPreamble(block, parts);
            }
            int start = 0;
            int firstLineBreak = block.indexOf('\n');
            if (firstLineBreak >= 0 || count(block) > settings.windowTokens()) {
                var labels = LABEL.matcher(block);
                while (labels.find()) {
                    int next = labels.start(1);
                    // Keep a short title with the first field immediately below it.
                    if (firstLineBreak >= 0 && next > firstLineBreak
                            && block.substring(firstLineBreak, next).isBlank()
                            && isHeading(block.substring(0, firstLineBreak).strip())) continue;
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

    // A title separated by whitespace still needs its first paragraph for classification.
    private static List<String> blocks(String text) {
        List<String> blocks = new ArrayList<>();
        var boundary = BLOCK.matcher(text);
        int start = 0;
        while (boundary.find()) {
            String block = text.substring(start, boundary.start()).strip();
            if (block.isEmpty()) {
                start = boundary.end();
                continue;
            }
            if (!block.contains("\n") && isHeading(block) && boundary.end() < text.length()
                    && text.charAt(boundary.end()) != '#') {
                var next = LABEL.matcher(text).region(boundary.end(), text.length());
                if (!next.lookingAt() || !next.group(1).endsWith(".")) continue;
            }
            blocks.add(block);
            start = boundary.end();
        }
        blocks.add(text.substring(start));
        return blocks;
    }

    // A heading after a long preamble starts a fresh opening, eligible for purpose inference.
    private String splitLongPreamble(String block, List<Part> parts) {
        int start = 0;
        int offset = 0;
        for (String line : block.split("\n")) {
            int next = offset + line.length() + 1;
            String candidate = line.strip();
            if (offset > start && next < block.length() && isHeading(candidate)
                    && Character.isUpperCase(candidate.codePointAt(0))
                    && count(block.substring(start, offset)) >= settings.windowTokens()) {
                windows(block.substring(start, offset).strip(), parts);
                start = offset;
            }
            offset = next;
        }
        return block.substring(start);
    }

    private static boolean isHeading(String line) {
        return !line.isEmpty() && shortLabel(line) && ".!?".indexOf(line.charAt(line.length() - 1)) < 0;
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
        // A colon or date can be part of the title. Limit the prompt by words and tokens.
        String first = clean.split("[\\n;.!?]|\\s+[—–-]\\s+", 2)[0].strip();
        String heading = firstWords(first.isEmpty() ? clean : first);
        // A numeric field in prose often starts the account or address detail.
        if (!clean.contains("\n")) heading = heading.replaceFirst("\\s+\\d[\\d,./-]*\\b.*$", "");
        int lineBreak = clean.indexOf('\n');
        if (lineBreak >= 0 && lineBreak <= first.length() + 1 && shortLabel(first)) {
            String context = clean.lines().skip(1).map(String::strip).filter(line -> !line.isEmpty())
                    .findFirst().orElse("");
            // Only keep the label before a field value on the following line.
            String label = context.replaceFirst("(?:[:;]|\\b\\d).*", "").strip();
            if (!label.isEmpty()) heading = firstWords(first + " " + label);
        }
        if (!heading.contains(" ") && WHITESPACE.matcher(text.strip()).find()) heading = firstWords(text);
        var spans = tokenizer.encode(heading, false, false).getCharTokenSpans();
        if (spans.length <= settings.headingTokens()) return heading;
        return heading.substring(0, heading.offsetByCodePoints(0, spans[settings.headingTokens() - 1].getEnd()));
    }

    private String firstWords(String text) {
        return String.join(" ", WHITESPACE.splitAsStream(text).limit(settings.headingWords()).toList());
    }
}
