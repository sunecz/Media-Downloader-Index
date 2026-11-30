package sune.app.mediadown.index.plugin.streamcz;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.Utils;

/** The state the website's server renders into its pages, {@code APP_SERVER_STATE = {... data : {...}}}. */
final class StreamCzState {

	private static final String MARK_STATE = "APP_SERVER_STATE = ";
	private static final String MARK_DATA = "data : ";

	private StreamCzState() {
	}

	/** @return the state's data, {@code null} if none */
	static JSONCollection of(Document page) {
		for(Element script : page.select("script:not([src])")) {
			String content = script.html();
			int index = content.indexOf(MARK_STATE);

			if(index < 0 || (index = content.indexOf(MARK_DATA, index)) < 0) {
				continue;
			}

			int start = index + MARK_DATA.length();
			return JSON.read(Utils.bracketSubstring(content, '{', '}', false, start, content.length()));
		}

		return null;
	}
}
