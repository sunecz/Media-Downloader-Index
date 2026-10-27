package sune.app.mediadown.index.sitemap;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

final class SitemapTestUtils {
	
	private SitemapTestUtils() {
	}
	
	static String xml(String... urls) {
		StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<urlset>\n");
		
		for(String url : urls) {
			String[] parts = url.split("\\|");
			sb.append("<url><loc>").append(parts[0]).append("</loc>");
			
			if(parts.length > 1) {
				sb.append("<lastmod>").append(parts[1]).append("</lastmod>");
			}
			
			sb.append("</url>\n");
		}
		
		return sb.append("</urlset>\n").toString();
	}
	
	static Sitemap sitemap(Path file, String... urls) throws IOException {
		Files.writeString(file, xml(urls), StandardCharsets.UTF_8);
		return Sitemap.of(file);
	}
}
