package sune.app.mediadown.index.plugin.ceskatelevize;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

/**
 * Parses the program's creators page ({@code /porady/<slug>/tvurci/}): headings (e.g.
 * {@code Účinkují}, {@code Tvůrci filmu}) with rows of an optional label (a role or a character)
 * and names, linked to {@code /lide/<slug>/} or plain.
 */
final class CreatorsPage {

	private static final Pattern PERSON_SLUG = Pattern.compile("/lide/([^/?#]+)/?");

	private CreatorsPage() {
	}

	private static String slug(Element link) {
		String rel = link.attr("rel").strip();

		if(!rel.isEmpty()) {
			return rel;
		}

		Matcher matcher = PERSON_SLUG.matcher(link.attr("href"));
		return matcher.find() ? matcher.group(1) : null;
	}

	private static boolean isPersonLink(Element element) {
		return element.tagName().equals("a") && PERSON_SLUG.matcher(element.attr("href")).find();
	}

	private static final class RowParser {

		private final List<Person> people = new ArrayList<>();
		private final StringBuilder text = new StringBuilder();
		private String label;
		private boolean labelDone;

		void parse(Element item) {
			walk(item);
			flushText();
		}

		private void walk(Element element) {
			for(Node node : element.childNodes()) {
				if(node instanceof TextNode textNode) {
					text.append(textNode.text());
				} else if(node instanceof Element child) {
					if(isPersonLink(child)) {
						flushText();
						labelDone = true;
						Element name = child.selectFirst(".name");
						String value = Names.clean((name != null ? name : child).text());

						if(!value.isEmpty()) {
							people.add(new Person(value, slug(child)));
						}
					} else {
						walk(child);
					}
				}
			}
		}

		// Plain names, the first text up to a colon is the label
		private void flushText() {
			String value = text.toString();
			text.setLength(0);

			if(!labelDone) {
				int colon = value.indexOf(':');

				if(colon >= 0) {
					label = Names.clean(value.substring(0, colon));
					value = value.substring(colon + 1);
				}

				labelDone = true;
			}

			for(String name : Names.split(value)) {
				people.add(new Person(name, null));
			}
		}
	}

	/** @return the rows in the page order, empty if the page has no creators */
	static List<Row> parse(Document document) {
		List<Row> rows = new ArrayList<>();
		Element root = document.getElementById("tvurciporadu");

		if(root == null) {
			return rows;
		}

		for(Element heading : root.select("h3")) {
			Element list = heading.nextElementSibling();

			if(list == null || !list.tagName().equals("ul")) {
				continue;
			}

			String title = Names.clean(heading.text());

			for(Element item : list.children()) {
				if(!item.tagName().equals("li")) {
					continue;
				}

				RowParser parser = new RowParser();
				parser.parse(item);

				if(!parser.people.isEmpty()) {
					rows.add(new Row(title, parser.label, List.copyOf(parser.people)));
				}
			}
		}

		return rows;
	}

	/** @param label a role or a character, {@code null} if none */
	static record Row(String heading, String label, List<Person> people) {
	}

	/** @param slug the website's identifier, {@code null} if not linked */
	static record Person(String name, String slug) {
	}
}
