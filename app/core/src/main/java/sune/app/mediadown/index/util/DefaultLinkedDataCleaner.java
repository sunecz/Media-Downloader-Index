package sune.app.mediadown.index.util;

import java.util.Objects;
import java.util.Set;

/**
 * Removes nulls, blank strings, empty collections and the given volatile keys, and strips strings
 * and removes U+0000 characters from them.
 * Volatile keys are keys whose values change without the content actually changing.
 */
public class DefaultLinkedDataCleaner implements LinkedDataCleaner {
	
	public static final DefaultLinkedDataCleaner INSTANCE = new DefaultLinkedDataCleaner(Set.of());
	
	private final Set<String> volatileKeys;
	
	public DefaultLinkedDataCleaner(Set<String> volatileKeys) {
		this.volatileKeys = Set.copyOf(Objects.requireNonNull(volatileKeys));
	}
	
	private static boolean isArray(JSON.JSONCollection collection) {
		return collection.type() == JSON.JSONType.ARRAY;
	}
	
	// Returns false if nothing was written
	private boolean write(JSON.JSONNode node, StringBuilder out) {
		if(node instanceof JSON.JSONCollection collection) {
			return write(collection, out);
		}
		
		JSON.JSONObject object = (JSON.JSONObject) node;
		
		switch(object.type()) {
			case NULL:
				return false;
			case BOOLEAN:
			case INTEGER:
			case DECIMAL:
				out.append(object.value());
				return true;
			default: {
				// U+0000 is not supported by PostgreSQL's jsonb
				String value = String.valueOf(object.value()).replace("\u0000", "").strip();
				
				if(value.isEmpty()) {
					return false;
				}
				
				out.append('"');
				JSON.JSONString.escape(value, out);
				out.append('"');
				return true;
			}
		}
	}
	
	private boolean write(JSON.JSONCollection collection, StringBuilder out) {
		boolean array = isArray(collection);
		int start = out.length();
		int count = 0;
		
		out.append(array ? '[' : '{');
		
		for(JSON.JSONNode node : collection) {
			if(!array && volatileKeys.contains(node.name())) {
				continue;
			}
			
			int mark = out.length();
			
			if(count > 0) {
				out.append(',');
			}
			
			if(!array) {
				out.append('"');
				JSON.JSONString.escape(node.name(), out);
				out.append("\":");
			}
			
			if(write(node, out)) {
				++count;
			} else {
				out.setLength(mark); // Drop the empty value, including its name
			}
		}
		
		if(count == 0) {
			out.setLength(start);
			return false;
		}
		
		out.append(array ? ']' : '}');
		return true;
	}
	
	@Override
	public String clean(JSON.JSONCollection data) {
		StringBuilder out = new StringBuilder();
		return write(data, out) ? out.toString() : (isArray(data) ? "[]" : "{}");
	}
}
