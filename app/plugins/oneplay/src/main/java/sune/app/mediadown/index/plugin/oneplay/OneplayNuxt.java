package sune.app.mediadown.index.plugin.oneplay;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;

/**
 * Decoder of the devalue output in Oneplay pages, {@code window.__NUXT__=(function(a,...){...}(...));},
 * parsing the emitted subset instead of executing it. Values are an ordered {@code Map}, {@code List},
 * {@code String}, {@code Long}, {@code Double}, {@code Boolean} or {@code null} (also for
 * {@code undefined}, {@code NaN} and infinities); {@code new X(...)} is its argument(s).
 */
final class OneplayNuxt {

	static final String MARKER = "window.__NUXT__=";

	private static final Map<String, Object> CONSTANTS;

	static {
		Map<String, Object> constants = new HashMap<>();
		constants.put("true", Boolean.TRUE);
		constants.put("false", Boolean.FALSE);
		constants.put("null", null);
		constants.put("undefined", null);
		constants.put("NaN", null);
		constants.put("Infinity", null);
		CONSTANTS = Collections.unmodifiableMap(constants);
	}

	private final Object root;

	private OneplayNuxt(Object root) {
		this.root = root;
	}

	/** @return {@code null} if the page has no data */
	static OneplayNuxt of(Document page) {
		for(Element script : page.select("script")) {
			String data = script.data();

			if(data.contains(MARKER)) {
				return parse(data);
			}
		}

		return null;
	}

	/** @param content text containing the {@code window.__NUXT__=} assignment */
	static OneplayNuxt parse(String content) {
		int index = content.indexOf(MARKER);

		if(index < 0) {
			throw new IllegalArgumentException("Not Nuxt data");
		}

		return new OneplayNuxt(new Parser(content, index + MARKER.length()).payload());
	}

	/** @return the value at the path of map keys and list indexes, or {@code null} */
	Object get(Object... path) {
		Object value = root;

		for(Object key : path) {
			if(value instanceof Map && key instanceof String) {
				value = ((Map<?, ?>) value).get(key);
			} else if(value instanceof List && key instanceof Integer) {
				List<?> list = (List<?>) value;
				int i = (Integer) key;
				value = i >= 0 && i < list.size() ? list.get(i) : null;
			} else {
				return null;
			}
		}

		return value;
	}

	Object root() {
		return root;
	}

	/** Shared values are repeated, cyclic references are {@code null}. */
	static String toJSON(Object value) {
		StringBuilder out = new StringBuilder();
		writeJSON(value, out, Collections.newSetFromMap(new IdentityHashMap<>()));
		return out.toString();
	}

	/** @return {@code null} if not a map or a list */
	static JSONCollection toCollection(Object value) {
		return value instanceof Map || value instanceof List ? JSON.read(toJSON(value)) : null;
	}

	private static void writeString(String value, StringBuilder out) {
		out.append('"');

		for(int i = 0, l = value.length(); i < l; ++i) {
			char c = value.charAt(i);

			switch(c) {
				case '"': out.append("\\\""); break;
				case '\\': out.append("\\\\"); break;
				case '\n': out.append("\\n"); break;
				case '\r': out.append("\\r"); break;
				case '\t': out.append("\\t"); break;
				default: {
					if(c < 0x20) {
						out.append(String.format("\\u%04x", (int) c));
					} else {
						out.append(c);
					}
				}
			}
		}

		out.append('"');
	}

	private static void writeJSON(Object value, StringBuilder out, Set<Object> path) {
		if(value == null) {
			out.append("null");
		} else if(value instanceof String) {
			writeString((String) value, out);
		} else if(value instanceof Double) {
			double d = (Double) value;
			out.append(Double.isFinite(d) ? Double.toString(d) : "null");
		} else if(value instanceof Long || value instanceof Boolean) {
			out.append(value);
		} else if(value instanceof Map || value instanceof List) {
			if(!path.add(value)) {
				out.append("null"); // Cyclic
				return;
			}

			if(value instanceof Map) {
				out.append('{');
				boolean first = true;

				for(Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet()) {
					if(!first) out.append(',');
					first = false;
					writeString(String.valueOf(entry.getKey()), out);
					out.append(':');
					writeJSON(entry.getValue(), out, path);
				}

				out.append('}');
			} else {
				out.append('[');
				boolean first = true;

				for(Object item : (List<?>) value) {
					if(!first) out.append(',');
					first = false;
					writeJSON(item, out, path);
				}

				out.append(']');
			}

			path.remove(value);
		} else {
			writeString(String.valueOf(value), out);
		}
	}

	private static final class Parser {

		private final String s;
		private int i;

		Parser(String s, int i) {
			this.s = Objects.requireNonNull(s);
			this.i = i;
		}

		private IllegalArgumentException error(String message) {
			int end = Math.min(s.length(), i + 40);
			return new IllegalArgumentException(message + " at " + i + ": '" + s.substring(i, end) + "'");
		}

		private void ws() {
			while(i < s.length() && Character.isWhitespace(s.charAt(i))) {
				++i;
			}
		}

		private boolean peek(String token) {
			ws();
			return s.startsWith(token, i);
		}

		private void eat(String token) {
			ws();

			if(!s.startsWith(token, i)) {
				throw error("Expected '" + token + "'");
			}

			i += token.length();
		}

		private boolean eatIf(String token) {
			if(peek(token)) {
				i += token.length();
				return true;
			}

			return false;
		}

		private static boolean isIdentifierStart(char c) {
			return Character.isLetter(c) || c == '_' || c == '$';
		}

		private static boolean isIdentifierPart(char c) {
			return isIdentifierStart(c) || Character.isDigit(c);
		}

		private String identifier() {
			ws();
			int start = i;

			if(i >= s.length() || !isIdentifierStart(s.charAt(i))) {
				throw error("Expected an identifier");
			}

			while(i < s.length() && isIdentifierPart(s.charAt(i))) {
				++i;
			}

			return s.substring(start, i);
		}

		private int hex(int from, int to) {
			if(to > s.length()) {
				throw error("Invalid escape");
			}

			return Integer.parseInt(s.substring(from, to), 16);
		}

		private String string() {
			ws();
			char quote = s.charAt(i);
			StringBuilder out = new StringBuilder();
			int j = i + 1;

			for(;; ) {
				if(j >= s.length()) {
					throw error("Unterminated string");
				}

				char c = s.charAt(j);

				if(c == quote) {
					break;
				}

				if(c != '\\') {
					out.append(c);
					++j;
					continue;
				}

				char n = s.charAt(j + 1);

				switch(n) {
					case 'n': out.append('\n'); j += 2; break;
					case 't': out.append('\t'); j += 2; break;
					case 'r': out.append('\r'); j += 2; break;
					case 'b': out.append('\b'); j += 2; break;
					case 'f': out.append('\f'); j += 2; break;
					case 'v': out.append('\u000b'); j += 2; break;
					case '0': out.append('\0'); j += 2; break;
					case 'x': out.append((char) hex(j + 2, j + 4)); j += 4; break;
					case 'u': {
						if(j + 2 < s.length() && s.charAt(j + 2) == '{') {
							int end = s.indexOf('}', j + 3);

							if(end < 0) {
								throw error("Invalid escape");
							}

							out.appendCodePoint(hex(j + 3, end));
							j = end + 1;
						} else {
							out.append((char) hex(j + 2, j + 6));
							j += 6;
						}

						break;
					}
					case '\n': j += 2; break; // Line continuation
					default: out.append(n); j += 2; break;
				}
			}

			i = j + 1;
			return out.toString();
		}

		private Object number() {
			int start = i;

			if(s.charAt(i) == '-') {
				++i;
			}

			boolean decimal = false;

			while(i < s.length()) {
				char c = s.charAt(i);

				if(Character.isDigit(c)) {
					++i;
				} else if(c == '.' || c == 'e' || c == 'E') {
					decimal = true;
					++i;

					if((c == 'e' || c == 'E') && i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
						++i;
					}
				} else {
					break;
				}
			}

			String text = s.substring(start, i);

			if(!decimal) {
				try {
					return Long.valueOf(text);
				} catch(NumberFormatException ex) {
					// Too large, as a decimal
				}
			}

			return Double.valueOf(text);
		}

		private List<Object> arguments(Map<String, Object> env, String close) {
			List<Object> values = new ArrayList<>();

			while(!peek(close)) {
				values.add(expression(env));

				if(!eatIf(",")) {
					break;
				}
			}

			eat(close);
			return values;
		}

		private Object expression(Map<String, Object> env) {
			ws();

			if(i >= s.length()) {
				throw error("Unexpected end");
			}

			char c = s.charAt(i);

			if(c == '"' || c == '\'') {
				return string();
			}

			if(c == '{') {
				++i;
				Map<String, Object> object = new LinkedHashMap<>();

				while(!peek("}")) {
					ws();
					char k = s.charAt(i);
					String key = k == '"' || k == '\'' ? string()
						: Character.isDigit(k) ? String.valueOf(number())
						: identifier();
					eat(":");
					object.put(key, expression(env));

					if(!eatIf(",")) {
						break;
					}
				}

				eat("}");
				return object;
			}

			if(c == '[') {
				++i;
				return arguments(env, "]");
			}

			if(Character.isDigit(c) || c == '-' || c == '.') {
				if(s.startsWith("-Infinity", i)) {
					i += "-Infinity".length();
					return null;
				}

				return number();
			}

			if(s.startsWith("void 0", i)) {
				i += "void 0".length();
				return null;
			}

			String name = identifier();

			if(name.equals("new")) {
				identifier(); // Constructor name
				eat("(");
				List<Object> args = arguments(env, ")");
				return args.isEmpty() ? null : args.size() == 1 ? args.get(0) : args;
			}

			if(name.equals("Object") && peek(".create")) {
				eat(".create");
				eat("(");
				arguments(env, ")");
				return new LinkedHashMap<String, Object>();
			}

			if(name.equals("Array") && peek("(")) {
				eat("(");
				List<Object> args = arguments(env, ")");
				List<Object> array = new ArrayList<>();

				if(args.size() == 1 && args.get(0) instanceof Long) {
					long length = (Long) args.get(0);

					for(long n = 0; n < length; ++n) {
						array.add(null);
					}
				} else {
					array.addAll(args);
				}

				return array;
			}

			if(CONSTANTS.containsKey(name)) {
				return CONSTANTS.get(name);
			}

			if(!env.containsKey(name)) {
				throw error("Unknown identifier '" + name + "'");
			}

			return env.get(name);
		}

		// Returns the position after the body
		private int skipBody(int from) {
			int depth = 1;
			int j = from;

			while(depth > 0) {
				if(j >= s.length()) {
					throw error("Unterminated function body");
				}

				char c = s.charAt(j);

				if(c == '"' || c == '\'') {
					int saved = i;
					i = j;
					string();
					j = i;
					i = saved;
					continue;
				}

				if(c == '{') ++depth;
				else if(c == '}') --depth;
				++j;
			}

			return j;
		}

		@SuppressWarnings("unchecked")
		private void assign(Object target, Object key, Object value) {
			if(target instanceof Map) {
				((Map<String, Object>) target).put(String.valueOf(key), value);
			} else if(target instanceof List && key instanceof Long) {
				List<Object> list = (List<Object>) target;
				int index = (int) (long) (Long) key;

				while(list.size() <= index) {
					list.add(null);
				}

				list.set(index, value);
			} else {
				throw error("Invalid assignment target");
			}
		}

		private Object member(Object target, Object key) {
			if(target instanceof Map) {
				return ((Map<?, ?>) target).get(String.valueOf(key));
			}

			if(target instanceof List && key instanceof Long) {
				List<?> list = (List<?>) target;
				long index = (Long) key;
				return index >= 0 && index < list.size() ? list.get((int) index) : null;
			}

			throw error("Invalid member access");
		}

		Object payload() {
			eat("(");
			eat("function");
			eat("(");
			List<String> params = new ArrayList<>();

			while(!peek(")")) {
				params.add(identifier());

				if(!eatIf(",")) {
					break;
				}
			}

			eat(")");
			eat("{");
			int body = i;
			i = skipBody(body);

			// Arguments first, they cannot refer to the parameters
			eat("(");
			List<Object> args = arguments(Map.of(), ")");
			Map<String, Object> env = new HashMap<>();

			for(int p = 0; p < params.size(); ++p) {
				env.put(params.get(p), p < args.size() ? args.get(p) : null);
			}

			i = body;

			for(;; ) {
				if(eatIf("return")) {
					return expression(env);
				}

				// identifier(.key|[expression])* = expression;
				String name = identifier();

				if(!env.containsKey(name)) {
					throw error("Unknown identifier '" + name + "'");
				}

				Object target = env.get(name);
				List<Object> keys = new ArrayList<>();

				for(;; ) {
					if(eatIf(".")) {
						keys.add(identifier());
					} else if(eatIf("[")) {
						keys.add(expression(env));
						eat("]");
					} else {
						break;
					}
				}

				if(keys.isEmpty()) {
					throw error("Assignment to a parameter");
				}

				eat("=");
				Object value = expression(env);

				for(int k = 0; k < keys.size() - 1; ++k) {
					target = member(target, keys.get(k));
				}

				assign(target, keys.get(keys.size() - 1), value);
				eatIf(";");
			}
		}
	}
}
