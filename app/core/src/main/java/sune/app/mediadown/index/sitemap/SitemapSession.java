package sune.app.mediadown.index.sitemap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;

/** The downloaded file replaces the previous one on commit and is deleted on discard. */
public final class SitemapSession {
	
	private final Path previousFile;
	private final Path currentFile;
	
	public SitemapSession(Path directory, String name) throws IOException {
		Objects.requireNonNull(directory);
		Objects.requireNonNull(name);
		
		Files.createDirectories(directory);
		this.previousFile = directory.resolve(name + ".xml").toAbsolutePath();
		this.currentFile = directory.resolve(name + ".xml.new").toAbsolutePath();
		
		// Leftover of a killed run
		Files.deleteIfExists(currentFile);
	}
	
	public void commit() throws IOException {
		Files.move(currentFile, previousFile, StandardCopyOption.REPLACE_EXISTING);
	}
	
	public void discard() throws IOException {
		Files.deleteIfExists(currentFile);
	}
	
	public Path previousFile() {
		return previousFile;
	}
	
	public Path currentFile() {
		return currentFile;
	}
}
