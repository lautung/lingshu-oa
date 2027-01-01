package com.lautung.lingshu.oa.kb.search.support;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 知识库正文按章节段落分块（#651，ADR 0112）：默认 512 Tokens、重叠 64。
 *
 * <p>Token 口径（不依赖模型、确定性可复现）：CJK 单字计 1，ASCII 字母/数字连续串计 1，
 * 标点与空白不计。分块边界优先跟随章节标题（新章节开新块）与段落；超长段落按 Token 上限切分；
 * 相邻块携带上一块尾部重叠窗口。图片与附件不解析、不产生检索文本（排除附件解析）。
 */
@Component
public class KbSearchChunker {

    private static final Set<String> BLOCK_TAGS = Set.of(
            "h1", "h2", "h3", "h4", "p", "li", "blockquote", "pre");
    private static final Set<String> HEADING_TAGS = Set.of("h1", "h2", "h3", "h4");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final String SENTENCE_BREAKS = "。！？；.!?;\n";

    public record Chunk(int chunkNo, String content, int tokenCount) {
    }

    private record Block(String text, boolean heading) {
    }

    private record Unit(int start, int end, int tokens) {
    }

    public List<Chunk> chunk(String htmlContent, int maxTokens, int overlapTokens) {
        if (maxTokens < 2) {
            throw new IllegalArgumentException("maxTokens 必须至少为 2");
        }
        int overlap = Math.max(0, Math.min(overlapTokens, maxTokens - 1));
        List<Block> blocks = extractBlocks(htmlContent);
        List<Block> pieces = new ArrayList<>();
        for (Block block : blocks) {
            if (estimateTokens(block.text()) <= maxTokens) {
                pieces.add(block);
            } else {
                // 超长段落按「窗口 - 重叠」切分：进入下一块时前面还要带上一块尾部重叠，合计仍不超窗口。
                for (String part : splitOversized(block.text(), Math.max(1, maxTokens - overlap))) {
                    pieces.add(new Block(part, false));
                }
            }
        }

        List<Chunk> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int currentTokens = 0;
        boolean fresh = false;
        String overlapText = "";
        for (Block piece : pieces) {
            if (piece.heading() && fresh) {
                overlapText = flush(chunks, current, true, overlap);
                currentTokens = estimateTokens(overlapText);
                current.setLength(0);
                if (!overlapText.isEmpty()) {
                    current.append(overlapText);
                }
                fresh = false;
            }
            int pieceTokens = estimateTokens(piece.text());
            if (currentTokens + pieceTokens > maxTokens) {
                if (fresh) {
                    overlapText = flush(chunks, current, true, overlap);
                    currentTokens = estimateTokens(overlapText);
                    current.setLength(0);
                    if (!overlapText.isEmpty()) {
                        current.append(overlapText);
                    }
                    fresh = false;
                }
                if (currentTokens > 0 && currentTokens + pieceTokens > maxTokens) {
                    // 重叠窗口挤占了本块空间：本块从空窗开始，保证每块不超上限（上一块已完整）。
                    current.setLength(0);
                    overlapText = "";
                    currentTokens = 0;
                }
            }
            if (current.length() > 0) {
                current.append('\n');
            }
            current.append(piece.text());
            currentTokens += pieceTokens;
            fresh = true;
            if (currentTokens >= maxTokens) {
                overlapText = flush(chunks, current, true, overlap);
                currentTokens = estimateTokens(overlapText);
                current.setLength(0);
                if (!overlapText.isEmpty()) {
                    current.append(overlapText);
                }
                fresh = false;
            }
        }
        if (fresh) {
            flush(chunks, current, true, overlap);
        }
        if (chunks.isEmpty()) {
            chunks.add(new Chunk(1, "", 0));
        }
        return List.copyOf(chunks);
    }

    /** 追加本块并返回其尾部重叠文本（不超过 overlap 个 Token）。 */
    private String flush(List<Chunk> chunks, StringBuilder current, boolean fresh, int overlap) {
        if (!fresh) {
            return "";
        }
        String text = current.toString().trim();
        chunks.add(new Chunk(chunks.size() + 1, text, estimateTokens(text)));
        return tailByTokens(text, overlap);
    }

    private List<Block> extractBlocks(String htmlContent) {
        List<Block> blocks = new ArrayList<>();
        if (htmlContent == null || htmlContent.isBlank()) {
            return blocks;
        }
        Document document = Jsoup.parseBodyFragment(htmlContent);
        for (Element element : document.body().select("h1, h2, h3, h4, p, li, blockquote, pre")) {
            String text = normalize(ownText(element));
            if (!text.isEmpty()) {
                blocks.add(new Block(text, HEADING_TAGS.contains(element.normalName())));
            }
        }
        if (blocks.isEmpty()) {
            String text = normalize(document.body().text());
            if (!text.isEmpty()) {
                blocks.add(new Block(text, false));
            }
        }
        return blocks;
    }

    private String ownText(Element element) {
        StringBuilder builder = new StringBuilder();
        appendOwnText(element, builder);
        return builder.toString();
    }

    private void appendOwnText(Node node, StringBuilder builder) {
        for (Node child : node.childNodes()) {
            if (child instanceof TextNode textNode) {
                builder.append(textNode.text());
            } else if (child instanceof Element element) {
                String tag = element.normalName();
                if ("br".equals(tag)) {
                    builder.append(' ');
                } else if ("img".equals(tag) || BLOCK_TAGS.contains(tag)
                        || "ul".equals(tag) || "ol".equals(tag)) {
                    // 图片不参与解析；嵌套块由 select 按文档顺序单独产出
                } else {
                    appendOwnText(element, builder);
                }
            }
        }
    }

    private String normalize(String text) {
        if (text == null) {
            return "";
        }
        return WHITESPACE.matcher(text).replaceAll(" ").trim();
    }

    private List<String> splitOversized(String text, int maxTokens) {
        List<String> parts = new ArrayList<>();
        String remaining = text;
        int guard = 0;
        while (!remaining.isEmpty() && guard < 10_000) {
            guard++;
            List<Unit> units = units(remaining);
            if (units.isEmpty()) {
                // 只剩标点/空白：没有可检索 Token，不产生尾块。
                break;
            }
            int tokens = 0;
            int cutUnitIndex = -1;
            for (int i = 0; i < units.size(); i++) {
                Unit unit = units.get(i);
                if (tokens + unit.tokens() > maxTokens) {
                    break;
                }
                tokens += unit.tokens();
                cutUnitIndex = i;
            }
            if (cutUnitIndex < 0) {
                cutUnitIndex = 0;
            }
            int cut = units.get(cutUnitIndex).end();
            // 尽量在句末标点处断开（至少切过一半），保持可读。
            int punctuation = lastBreak(remaining, 0, cut);
            if (punctuation > remaining.length() / 2 && punctuation <= cut) {
                cut = punctuation;
            }
            String part = remaining.substring(0, cut).trim();
            if (!part.isEmpty()) {
                parts.add(part);
            }
            remaining = remaining.substring(cut).trim();
        }
        return parts;
    }

    private int lastBreak(String text, int start, int cut) {
        for (int i = cut - 1; i >= Math.max(0, start); i--) {
            if (SENTENCE_BREAKS.indexOf(text.charAt(i)) >= 0) {
                return i + 1;
            }
        }
        return -1;
    }

    private String tailByTokens(String text, int maxTokens) {
        if (maxTokens <= 0 || text.isEmpty()) {
            return "";
        }
        List<Unit> units = units(text);
        int tokens = 0;
        int start = text.length();
        for (int i = units.size() - 1; i >= 0; i--) {
            Unit unit = units.get(i);
            if (tokens + unit.tokens() > maxTokens) {
                break;
            }
            tokens += unit.tokens();
            start = unit.start();
        }
        return text.substring(start).trim();
    }

    private List<Unit> units(String text) {
        List<Unit> units = new ArrayList<>();
        int index = 0;
        while (index < text.length()) {
            int codePoint = text.codePointAt(index);
            int charCount = Character.charCount(codePoint);
            if (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN) {
                units.add(new Unit(index, index + charCount, 1));
                index += charCount;
            } else if (Character.isLetterOrDigit(codePoint)) {
                int start = index;
                index += charCount;
                while (index < text.length()) {
                    int next = text.codePointAt(index);
                    if (Character.UnicodeScript.of(next) == Character.UnicodeScript.HAN
                            || !Character.isLetterOrDigit(next)) {
                        break;
                    }
                    index += Character.charCount(next);
                }
                units.add(new Unit(start, index, 1));
            } else {
                index += charCount;
            }
        }
        return units;
    }

    /** Token 估算：CJK 单字 1，ASCII 字母/数字连续串 1，其余 0；与分块窗口同一口径。 */
    public static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int tokens = 0;
        int index = 0;
        while (index < text.length()) {
            int codePoint = text.codePointAt(index);
            index += Character.charCount(codePoint);
            if (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN) {
                tokens++;
            } else if (Character.isLetterOrDigit(codePoint)) {
                tokens++;
                while (index < text.length()) {
                    int next = text.codePointAt(index);
                    if (Character.UnicodeScript.of(next) == Character.UnicodeScript.HAN
                            || !Character.isLetterOrDigit(next)) {
                        break;
                    }
                    index += Character.charCount(next);
                }
            }
        }
        return tokens;
    }
}
