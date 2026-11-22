package sune.app.mediadown.index.sitemap;

import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;

import javax.xml.namespace.QName;
import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.events.XMLEvent;

import sune.app.mediadown.index.Shared;

public final class SitemapUrlIterator implements Iterator<SitemapUrlEntry>, AutoCloseable {
	
	/** Sitemap document type: its root and entry elements. */
	public static enum Type {
		
		/** {@code <urlset><url>} */
		URLSET("urlset", "url"),
		/** {@code <sitemapindex><sitemap>} */
		INDEX("sitemapindex", "sitemap");
		
		private final String root;
		private final String item;
		
		private Type(String root, String item) {
			this.root = root;
			this.item = item;
		}
		
		public String root() {
			return root;
		}
		
		public String item() {
			return item;
		}
	}
	
	private final XMLEventReader reader;
	private final Type type;
	private SitemapUrlEntry next;
	private SitemapUrlEntry.Builder builder = new SitemapUrlEntry.Builder();
	private String lastName;
	private boolean inUrl;
	private boolean rootChecked;
	private int depth;
	private int itemDepth;
	private String itemNamespace;
	
	public SitemapUrlIterator(InputStream in) throws IOException {
		this(in, Type.URLSET);
	}
	
	public SitemapUrlIterator(InputStream in, Type type) throws IOException {
		this.type = Objects.requireNonNull(type);
		XMLInputFactory f = XMLInputFactory.newFactory();
		f.setProperty(XMLInputFactory.IS_COALESCING, true);
		f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
		
		XMLEventReader r;
		try {
			r = f.createXMLEventReader(in, Shared.CHARSET.name());
		} catch(XMLStreamException ex) {
			throw new IOException(ex);
		}
		
		this.reader = r;
		advance();
	}
	
	private void advance() {
		next = null;
		
		try {
			while(reader.hasNext()) {
				XMLEvent event = reader.nextEvent();
				
				switch(event.getEventType()) {
					case XMLStreamConstants.START_ELEMENT: {
						QName qname = event.asStartElement().getName();
						String name = qname.getLocalPart();
						++depth;
						
						if(!rootChecked) {
							rootChecked = true;
							
							if(!type.root().equals(name)) {
								throw new IllegalStateException(
									"Unexpected sitemap root element: " + name
								);
							}
						}
						
						if(!inUrl && type.item().equals(name)) {
							inUrl = true;
							itemDepth = depth;
							itemNamespace = qname.getNamespaceURI();
							builder.reset();
						}
						
						// Only the item's own fields, not those of extensions (e.g. <image:image><image:loc>)
						lastName = inUrl && depth == itemDepth + 1 && qname.getNamespaceURI().equals(itemNamespace)
							? name
							: null;
						break;
					}
					case XMLStreamConstants.CHARACTERS: {
						if(inUrl && lastName != null && !event.asCharacters().isWhiteSpace()) {
							String text = event.asCharacters().getData().trim();
							
							switch(lastName) {
								case "loc": builder.setLoc(text); break;
								case "lastmod": builder.setLastmod(text); break;
							}
						}
						
						break;
					}
					case XMLStreamConstants.END_ELEMENT: {
						String name = event.asEndElement().getName().getLocalPart();
						lastName = null;
						int closed = depth--;
						
						if(inUrl && closed == itemDepth && type.item().equals(name)) {
							inUrl = false;
							next = builder.build();
							return; // Entry is ready
						}
						
						break;
					}
				}
			}
			
			reader.close();
		} catch(XMLStreamException ex) {
			throw new RuntimeException(ex);
		}
	}
	
	@Override
	public boolean hasNext() {
		return next != null;
	}
	
	@Override
	public SitemapUrlEntry next() {
		if(next == null) {
			throw new NoSuchElementException();
		}
		
		SitemapUrlEntry out = next;
		advance();
		return out;
	}
	
	@Override
	public void close() throws Exception {
		reader.close();
	}
}
