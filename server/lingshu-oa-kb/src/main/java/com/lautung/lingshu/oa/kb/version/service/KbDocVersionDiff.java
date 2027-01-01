package com.lautung.lingshu.oa.kb.version.service;

import com.lautung.lingshu.oa.vo.kb.KbDocDiffOpVo;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.util.ArrayList;
import java.util.List;

/**
 * 知识文档文本块级差异（#640 T08 / #648，ADR 0110）：diff 的唯一 owner。
 *
 * <p>先把 HTML 按块（段落 / 标题 / 列表项 / 引用 / 代码块）切成纯文本再 diff，不比较排版细节
 * （spec「首期不精确比较复杂排版」）：行内加粗、链接、class 等差异不产生 op，只比较块的文字与顺序。
 * 输出结构化 ops（equal / insert / delete，连续同类型合并），供 T09 并排/行内视图与本票的冲突对比共用。
 * 纯函数，不依赖 Spring。
 */
public final class KbDocVersionDiff {

    public static final String EQUAL = "equal";
    public static final String INSERT = "insert";
    public static final String DELETE = "delete";

    /** 嵌套块只取最内层（blockquote > p 取 p），外层容器不重复计入。 */
    private static final String BLOCK_SELECTOR =
            "p, h1, h2, h3, h4, h5, h6, li, pre, blockquote, td, th, dd, dt, figcaption";

    /**
     * LCS 表格上限（n × m）。正文上限 100000 字符，正常文档块数在数千以内；超过上限退化为
     * 整删整插——仍是合法 ops，只是不细分公共段。
     */
    private static final long MAX_LCS_CELLS = 4_000_000L;

    private KbDocVersionDiff() {
    }

    /** HTML → 按块的纯文本列表（文档顺序，空白折叠）。无块元素的纯文本按换行切块。 */
    public static List<String> blocks(String html) {
        List<String> blocks = new ArrayList<>();
        if (html == null || html.isBlank()) {
            return blocks;
        }
        Document document = Jsoup.parseBodyFragment(html);
        for (Element element : document.body().select(BLOCK_SELECTOR)) {
            // jsoup 的 Element.select 会把元素自身也算进去（h2.select("h2") == [h2]），
            // 嵌套判定要从子元素出发：blockquote > p 只取 p，容器不重复计入。
            if (!element.children().select(BLOCK_SELECTOR).isEmpty()) {
                continue;
            }
            blocks.add(normalize(element.text()));
        }
        if (blocks.isEmpty()) {
            // 纯文本（没有任何块元素）：wholeText 保留换行，按行切块；text() 会把换行折叠成空格
            for (String line : document.body().wholeText().split("\\n")) {
                String piece = normalize(line);
                if (!piece.isEmpty()) {
                    blocks.add(piece);
                }
            }
        }
        return blocks;
    }

    /** 两份正文的块级差异。 */
    public static List<KbDocDiffOpVo> diffHtml(String fromHtml, String toHtml) {
        return diffBlocks(blocks(fromHtml), blocks(toHtml));
    }

    /** 两个文本块序列的差异（LCS，连续同类型合并）。 */
    public static List<KbDocDiffOpVo> diffBlocks(List<String> from, List<String> to) {
        List<String> a = from == null ? List.of() : from;
        List<String> b = to == null ? List.of() : to;
        if (a.isEmpty() && b.isEmpty()) {
            return List.of();
        }
        if (a.isEmpty()) {
            return List.of(new KbDocDiffOpVo(INSERT, b));
        }
        if (b.isEmpty()) {
            return List.of(new KbDocDiffOpVo(DELETE, a));
        }
        if ((long) a.size() * b.size() > MAX_LCS_CELLS) {
            return List.of(new KbDocDiffOpVo(DELETE, a), new KbDocDiffOpVo(INSERT, b));
        }

        int n = a.size();
        int m = b.size();
        // lcs[i][j] = a[i..] 与 b[j..] 的最长公共子序列长度
        int[][] lcs = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                lcs[i][j] = a.get(i).equals(b.get(j))
                        ? lcs[i + 1][j + 1] + 1
                        : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }

        List<KbDocDiffOpVo> ops = new ArrayList<>();
        List<String> pending = new ArrayList<>();
        String pendingType = null;
        int i = 0;
        int j = 0;
        while (i < n && j < m) {
            String type;
            String block;
            if (a.get(i).equals(b.get(j))) {
                type = EQUAL;
                block = a.get(i);
                i++;
                j++;
            } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
                type = DELETE;
                block = a.get(i);
                i++;
            } else {
                type = INSERT;
                block = b.get(j);
                j++;
            }
            // 先按类型切换落段，再入段：反过来会把新类型的块混进上一段
            pendingType = flush(ops, pending, pendingType, type);
            pending.add(block);
        }
        while (i < n) {
            pendingType = flush(ops, pending, pendingType, DELETE);
            pending.add(a.get(i));
            i++;
        }
        while (j < m) {
            pendingType = flush(ops, pending, pendingType, INSERT);
            pending.add(b.get(j));
            j++;
        }
        flush(ops, pending, pendingType, null);
        return ops;
    }

    /** 类型切换时把累积的段落落成一条 op（空段不落）；返回新的累积类型。 */
    private static String flush(List<KbDocDiffOpVo> ops, List<String> pending, String pendingType,
                                String type) {
        if (pendingType != null && !pendingType.equals(type) && !pending.isEmpty()) {
            ops.add(new KbDocDiffOpVo(pendingType, List.copyOf(pending)));
            pending.clear();
        }
        return type;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").trim();
    }
}
