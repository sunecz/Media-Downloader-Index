package sune.app.mediadown.index.plugin.iprima;

import java.util.Objects;
import java.util.Set;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import sune.app.mediadown.index.task.ListTask;
import sune.app.mediadown.index.util.CheckedConsumer;
import sune.app.mediadown.index.util.JSON;
import sune.app.mediadown.index.util.JSON.JSONCollection;
import sune.app.mediadown.index.util.JSON.JSONNode;
import sune.app.mediadown.index.util.JSON.JSONObject;
import sune.app.mediadown.index.util.JSON.JSONType;

public final class PrimaCommon {
	
	// Forbid anyone to create an instance of this class
	private PrimaCommon() {
	}
	
	public static final void error(Throwable throwable) {
		if(throwable == null) {
			return;
		}
		
		throw new RuntimeException(throwable);
	}
	
	public static final <T> CheckedConsumer<ListTask<T>> handleErrors(CheckedConsumer<ListTask<T>> action) {
		return ((task) -> {
			try {
				action.accept(task);
			} catch(Exception ex) {
				// More user-friendly error messages
				error(ex);
			}
		});
	}
	
	public static class TranslatableException extends Exception {
		
		private static final long serialVersionUID = 2966737246033320221L;
		
		protected final String translationPath;
		
		protected TranslatableException(String translationPath) {
			super();
			this.translationPath = Objects.requireNonNull(translationPath);
		}
		
		protected TranslatableException(String translationPath, Throwable cause) {
			super(cause);
			this.translationPath = Objects.requireNonNull(translationPath);
		}
		
		public String translationPath() {
			return translationPath;
		}
	}
	
	public static class MessageException extends Exception {
		
		private static final long serialVersionUID = -3290197439712588070L;
		
		protected final String message;
		
		protected MessageException(String message) {
			super();
			this.message = Objects.requireNonNull(message);
		}
		
		protected MessageException(String message, Throwable cause) {
			super(cause);
			this.message = Objects.requireNonNull(message);
		}
		
		public String message() {
			return message;
		}
	}
	
	/**
	 * Data of a Nuxt page, i.e. the payload in the {@code __NUXT_DATA__} script element.
	 * <p>
	 * The decoded tree is read-only: values referenced from more places are shallow copies
	 * that share their children.
	 */
	public static final class Nuxt {
		
		private static final String SCRIPT_ID = "__NUXT_DATA__";
		
		private final JSONCollection root;
		
		private Nuxt(JSONCollection root) {
			this.root = Objects.requireNonNull(root);
		}
		
		/** Extracts the Nuxt data from an HTML string. */
		public static final Nuxt extract(String html) {
			int idx, start, end;
			
			if((idx = html.indexOf("id=\"" + SCRIPT_ID + "\"")) < 0
					|| (start = html.indexOf('>', idx)) < 0
					|| (end = html.indexOf("</script>", start)) < 0) {
				throw new IllegalStateException("Nuxt data do not exist");
			}
			
			return parse(html.substring(start + 1, end));
		}
		
		/** Extracts the Nuxt data from an already parsed HTML document. */
		public static final Nuxt of(Document document) {
			Element script = document.selectFirst("script#" + SCRIPT_ID);
			
			if(script == null) {
				throw new IllegalStateException("Nuxt data do not exist");
			}
			
			return parse(script.data());
		}
		
		/** Parses the Nuxt payload itself, i.e. the content of the script element. */
		public static final Nuxt parse(String content) {
			return new Nuxt(Parser.parse(content.strip()));
		}
		
		public String get(String name, String defaultValue) {
			JSONObject object = data().getObject(name);
			
			if(object == null) {
				return defaultValue;
			}
			
			return object.stringValue();
		}
		
		public JSONCollection root() {
			return root;
		}
		
		public JSONCollection data() {
			return root.getCollection("data");
		}
		
		public JSONCollection state() {
			return root.getCollection("state");
		}

		// The payload is in the devalue format (https://github.com/Rich-Harris/devalue),
		// the revivers are defined by Nuxt (nuxt/src/app/plugins/revive-payload.client.ts).
		// Updated: 2024-10-03
		private static final class Parser {
			
			private static final int UNDEFINED = -1;
			private static final int ARRAY_HOLE = -2;
			private static final int NAN = -3;
			private static final int POSITIVE_INFINITY = -4;
			private static final int NEGATIVE_INFINITY = -5;
			private static final int NEGATIVE_ZERO = -6;
			
			// Nuxt revivers whose value is the revived data themselves.
			// Simplified as opposed to the original code to always return just the object itself.
			private static final Set<String> REVIVERS = Set.of(
				"Reactive", "ShallowReactive", "Ref", "ShallowRef", "NuxtError", "Island"
			);
			
			// Nuxt revivers of empty refs, "_" means undefined
			private static final Set<String> REVIVERS_EMPTY = Set.of(
				"EmptyRef", "EmptyShallowRef"
			);
			
			private static final JSONNode orNull(JSONNode node) {
				return node != null ? node : JSONObject.ofNull();
			}
			
			private static final String keyOf(JSONNode node) {
				return node instanceof JSONObject object ? object.stringValue() : String.valueOf(node);
			}
			
			private static final boolean isUndefinedMarker(JSONNode node) {
				return node instanceof JSONObject object
							&& object.type() == JSONType.STRING
							&& "_".equals(object.stringValue());
			}
			
			/**
			 * Revives the value at the given index of the payload.
			 * 
			 * @param values  The payload, i.e. the flat array of all values.
			 * @param revived Already revived values, by their index.
			 * @param index   Index of the value to revive, or a special negative reference.
			 */
			private static final JSONNode revive(JSONCollection values, JSONNode[] revived, int index) {
				if(index == UNDEFINED) return JSONObject.ofNull();
				if(index == NAN) return JSONObject.ofDouble(Double.NaN);
				if(index == POSITIVE_INFINITY) return JSONObject.ofDouble(Double.POSITIVE_INFINITY);
				if(index == NEGATIVE_INFINITY) return JSONObject.ofDouble(Double.NEGATIVE_INFINITY);
				if(index == NEGATIVE_ZERO) return JSONObject.ofDouble(-0.0);
				if(index < 0 || index >= revived.length)
					throw new IllegalStateException("Invalid Nuxt reference: " + index);
				// Only the first occurrence is the node itself, so that no node is in more places
				if(revived[index] != null) return revived[index].copy();
				
				JSONNode value = values.get(index);
				
				if(value == null
						|| !value.isCollection()
						|| ((JSONCollection) value).isEmpty()) {
					revived[index] = value;
					return value;
				}
				
				JSONCollection item = (JSONCollection) value;
				
				if(item.type() == JSONType.ARRAY) {
					JSONNode first = item.get(0);
					
					if(first.type() == JSONType.STRING || first.type() == JSONType.STRING_UNQUOTED) {
						String type = ((JSONObject) first).stringValue();
						
						if(REVIVERS.contains(type)) {
							JSONNode node = revive(values, revived, item.getInt(1));
							revived[index] = node;
							return node;
						}
						
						if(REVIVERS_EMPTY.contains(type)) {
							JSONNode node = revive(values, revived, item.getInt(1));
							revived[index] = isUndefinedMarker(node) ? JSONObject.ofNull() : node;
							return revived[index];
						}
						
						switch(type) {
							case "Date":
								revived[index] = item.get(1);
								break;
							case "Set": {
								// Elements of a Set are unique already
								JSONCollection set = JSONCollection.emptyArray();
								revived[index] = set;
								
								for(int i = 1; i < item.length(); ++i) {
									set.add(orNull(revive(values, revived, item.getInt(i))));
								}
								
								break;
							}
							case "Map":
							// "null" (an object without a prototype) differs from "Map" only in that
							// its keys are stored directly instead of being references.
							case "null": {
								boolean directKeys = type.equals("null");
								JSONCollection map = JSONCollection.empty();
								revived[index] = map;
								
								for(int i = 1; i < item.length(); i += 2) {
									String key = directKeys
										? keyOf(item.get(i))
										: keyOf(revive(values, revived, item.getInt(i)));
									map.set(key, orNull(revive(values, revived, item.getInt(i + 1))));
								}
								
								break;
							}
							case "RegExp":
								revived[index] = item;
								break;
							case "Object":
							case "BigInt":
								revived[index] = item.get(1);
								break;
							default:
								throw new IllegalStateException("Unknown type " + type);
						}
					} else {
						JSONCollection array = JSONCollection.emptyArray();
						revived[index] = array;
						
						for(int i = 0; i < item.length(); ++i) {
							int ref = item.getInt(i);
							// Keep the indexes of the following elements by filling holes with null
							array.add(ref == ARRAY_HOLE ? JSONObject.ofNull() : orNull(revive(values, revived, ref)));
						}
					}
				} else {
					JSONCollection object = JSONCollection.empty();
					revived[index] = object;
					
					for(JSONObject property : item.objectsIterable()) {
						int ref = property.intValue();
						object.set(property.name(), orNull(revive(values, revived, ref)));
					}
				}
				
				return revived[index];
			}
			
			private static final JSONCollection decode(JSONCollection values) {
				if(values.type() != JSONType.ARRAY || values.isEmpty()) {
					throw new IllegalStateException("Invalid input");
				}
				
				JSONNode root = revive(values, new JSONNode[values.length()], 0);
				
				if(root == null || !root.isCollection()) {
					throw new IllegalStateException("Not a collection");
				}
				
				return (JSONCollection) root;
			}
			
			public static final JSONCollection parse(String content) {
				return decode(JSON.read(content));
			}
		}
	}
}
