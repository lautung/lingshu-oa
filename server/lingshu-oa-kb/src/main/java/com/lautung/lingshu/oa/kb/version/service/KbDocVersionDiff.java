package com.lautung.lingshu.oa.kb.version.service;

import com.lautung.lingshu.oa.process.attachment.AttachmentView;
import com.lautung.lingshu.oa.vo.kb.KbDocAttachmentVo;
import com.lautung.lingshu.oa.vo.kb.KbDocDiffOpVo;
import com.lautung.lingshu.oa.vo.kb.KbDocFileDiffVo;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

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

    // ---------------------------------------------------------------------
    // 文件差异（#640 T09 / #649）：图片按 id、附件按 object_key 判定同一文件
    // ---------------------------------------------------------------------

    /**
     * 版本自有附件行及其对象键：{@code view.id} 是该版本的 {@code kb.doc.version} 行 id（下载用），
     * {@code objectKey} 是「同一文件」的判定依据——版本行是发布时复制出的自有行，同一文件在两版里
     * 行 id 不同、对象键相同。
     */
    public record AttachmentFile(AttachmentView view, String objectKey) {
    }

    /** 图片 id 集合差异：按 {@code kb_image.id} 比较，输出升序去重的新增 / 删除 / 未变三组。 */
    public static KbDocFileDiffVo<Long> diffImages(Collection<Long> from, Collection<Long> to) {
        return partition(from == null ? Set.of() : from, to == null ? Set.of() : to,
                Function.identity(), Function.identity());
    }

    /**
     * 附件差异：按 {@code objectKey} 判定同一文件（不是行 id）。「未变」与「新增」取目标侧的行，
     * 「删除」取来源侧的行——每项都回传该侧自有的行 id 与文件名 / 类型 / 大小。
     */
    public static KbDocFileDiffVo<KbDocAttachmentVo> diffAttachments(Collection<AttachmentFile> from,
                                                                       Collection<AttachmentFile> to) {
        return partition(from == null ? List.of() : from, to == null ? List.of() : to,
                AttachmentFile::objectKey,
                file -> new KbDocAttachmentVo(file.view().id(), file.view().fileName(),
                        file.view().contentType(), file.view().sizeBytes()));
    }

    /**
     * 按 {@code keyOf} 分三组：只在 to 的进 added，只在 from 的进 removed，两侧都有的进 unchanged
     * （取 to 侧的项）。输出按 key 升序，结果确定可复现；同一侧内 key 重复时保留先出现的一项。
     */
    private static <V, K extends Comparable<K>, T> KbDocFileDiffVo<T> partition(
            Collection<V> from, Collection<V> to, Function<V, K> keyOf, Function<V, T> itemOf) {
        Map<K, V> fromByKey = new TreeMap<>();
        for (V value : from) {
            K key = keyOf.apply(value);
            if (key != null) {
                fromByKey.putIfAbsent(key, value);
            }
        }
        Map<K, V> toByKey = new TreeMap<>();
        for (V value : to) {
            K key = keyOf.apply(value);
            if (key != null) {
                toByKey.putIfAbsent(key, value);
            }
        }
        KbDocFileDiffVo<T> diff = new KbDocFileDiffVo<>();
        for (Map.Entry<K, V> entry : toByKey.entrySet()) {
            (fromByKey.containsKey(entry.getKey()) ? diff.getUnchanged() : diff.getAdded())
                    .add(itemOf.apply(entry.getValue()));
        }
        for (Map.Entry<K, V> entry : fromByKey.entrySet()) {
            if (!toByKey.containsKey(entry.getKey())) {
                diff.getRemoved().add(itemOf.apply(entry.getValue()));
            }
        }
        return diff;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").trim();
    }
}
