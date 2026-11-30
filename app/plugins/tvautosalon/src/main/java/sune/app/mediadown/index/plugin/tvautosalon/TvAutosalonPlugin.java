package sune.app.mediadown.index.plugin.tvautosalon;

import sune.app.mediadown.index.Websites;
import sune.app.mediadown.index.plugin.Plugin;
import sune.app.mediadown.index.plugin.PluginBase;

@Plugin(
	name    = "tvautosalon",
	title   = "Autosalon.tv",
	version = "0.0.1",
	author  = "Sune"
)
public class TvAutosalonPlugin extends PluginBase {
	
	@Override
	public void initialize() throws Exception {
		Websites.register(plugin().name(), TvAutosalonWebsite.class);
	}
}
