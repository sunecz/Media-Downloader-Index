package sune.app.mediadown.index.plugin.markizaplus;

import sune.app.mediadown.index.Websites;
import sune.app.mediadown.index.plugin.Plugin;
import sune.app.mediadown.index.plugin.PluginBase;

@Plugin(
	name    = "markizaplus",
	title   = "TV Markíza",
	version = "0.0.1",
	author  = "Sune"
)
public class MarkizaPlusPlugin extends PluginBase {
	
	@Override
	public void initialize() throws Exception {
		Websites.register(plugin().name(), MarkizaPlusWebsite.class);
	}
}
