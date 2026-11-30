package sune.app.mediadown.index.plugin.streamcz;

import sune.app.mediadown.index.Websites;
import sune.app.mediadown.index.plugin.Plugin;
import sune.app.mediadown.index.plugin.PluginBase;

@Plugin(
	name    = "streamcz",
	title   = "Stream.cz",
	version = "0.0.1",
	author  = "Sune"
)
public class StreamCzPlugin extends PluginBase {
	
	@Override
	public void initialize() throws Exception {
		Websites.register(plugin().name(), StreamCzWebsite.class);
	}
}
