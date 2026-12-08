package com.feige.v2.platform.operation;

import java.util.Objects;
import java.util.Set;
import java.net.URI;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;
import org.jsoup.safety.Safelist;

/** Server-side HTML allowlist for operator-authored public agreement content. */
final class AgreementContentSanitizer {

    private static final Safelist ALLOWED = new Safelist()
            .addTags("p", "br", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "ul", "ol", "li",
                    "strong", "b", "em", "i", "u", "s", "del", "sup", "sub", "hr", "a", "img",
                    "table", "thead", "tbody", "tr", "th", "td")
            .addAttributes("a", "href", "title")
            .addAttributes("img", "src", "alt", "title", "width", "height")
            .addAttributes("ol", "start")
            .addAttributes("th", "colspan", "rowspan", "align")
            .addAttributes("td", "colspan", "rowspan", "align");

    private static final Set<String> LINK_SCHEMES = Set.of("http", "https", "mailto");

    String sanitize(String html) {
        Objects.requireNonNull(html, "html");
        Document.OutputSettings outputSettings = new Document.OutputSettings().prettyPrint(false);
        String cleaned = Jsoup.clean(html, "", ALLOWED, outputSettings);
        Document fragment = Jsoup.parseBodyFragment(cleaned);
        for (Element link : fragment.select("a[href]")) {
            if (!safeUrl(link.attr("href"), LINK_SCHEMES)) {
                link.removeAttr("href");
            }
        }
        for (Element image : fragment.select("img")) {
            if (AgreementImageReferences.idOf(image.attr("src")) == null) {
                image.replaceWith(new TextNode(image.attr("alt")));
            }
        }
        return fragment.body().html();
    }

    private static boolean safeUrl(String raw, Set<String> allowedSchemes) {
        String value = raw == null ? "" : raw.strip();
        if (value.isEmpty() || value.indexOf('\\') >= 0 || value.startsWith("//")) {
            return false;
        }
        if (value.startsWith("/")) {
            return true;
        }
        String compact = value.replaceAll("[\\p{Cntrl}\\s]+", "");
        try {
            URI uri = URI.create(compact);
            if (uri.isAbsolute()) {
                return allowedSchemes.contains(uri.getScheme().toLowerCase(java.util.Locale.ROOT));
            }
            return !compact.isEmpty() && compact.charAt(0) != ':';
        } catch (IllegalArgumentException invalidUri) {
            return false;
        }
    }
}
