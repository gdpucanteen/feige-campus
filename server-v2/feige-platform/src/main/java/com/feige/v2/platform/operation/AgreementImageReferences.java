package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import java.util.List;
import java.util.Comparator;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;
import java.util.function.Function;

/** Stable image references stored with agreement HTML. */
public final class AgreementImageReferences {
    public static final String PREFIX = "/api/v2/agreements/images/";
    private static final Pattern REFERENCE = Pattern.compile(
            "^" + PREFIX + "([0-9a-f-]{36})/preview$");
    private static final int LIMIT = 20;

    private AgreementImageReferences() { }

    static PublicId idOf(String path) {
        var match = REFERENCE.matcher(path);
        return match.matches() && PublicId.isValid(match.group(1)) ? PublicId.parse(match.group(1)) : null;
    }

    public static List<PublicId> fromHtml(String html) {
        var images = Jsoup.parseBodyFragment(html).select("img");
        if (images.size() > LIMIT) throw ErrorCode.VALIDATION_FAILED.of("每篇规则最多使用 20 张图片");
        return images.stream().map(AgreementImageReferences::requireHosted).distinct()
                .sorted(Comparator.comparing(PublicId::value)).toList();
    }

    public static List<PublicId> hostedIds(String html) {
        return Jsoup.parseBodyFragment(html).select("img[src]").stream()
                .map(image -> idOf(image.attr("src"))).filter(java.util.Objects::nonNull).distinct()
                .sorted(Comparator.comparing(PublicId::value)).toList();
    }

    public static String render(String html, Function<PublicId, String> resolve) {
        if (hostedIds(html).isEmpty()) return html;
        var fragment = Jsoup.parseBodyFragment(html);
        for (Element image : fragment.select("img[src]")) {
            PublicId id = idOf(image.attr("src"));
            String url = id == null ? null : resolve.apply(id);
            if (url == null) image.replaceWith(new TextNode(image.attr("alt")));
            else image.attr("src", url);
        }
        return fragment.body().html();
    }

    private static PublicId requireHosted(Element image) {
        PublicId id = idOf(image.attr("src"));
        if (id == null || image.attr("alt").isBlank()) {
            throw ErrorCode.VALIDATION_FAILED.of("规则图片须从素材上传入口添加，并填写替代文字");
        }
        return id;
    }
}
