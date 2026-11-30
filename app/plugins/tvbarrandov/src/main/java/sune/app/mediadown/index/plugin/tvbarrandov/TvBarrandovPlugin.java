package sune.app.mediadown.index.plugin.tvbarrandov;

import sune.app.mediadown.index.Websites;
import sune.app.mediadown.index.plugin.Plugin;
import sune.app.mediadown.index.plugin.PluginBase;

@Plugin(
	name    = "tvbarrandov",
	title   = "TV Barrandov",
	version = "0.0.1",
	author  = "Sune"
)
public class TvBarrandovPlugin extends PluginBase {
	
	@Override
	public void initialize() throws Exception {
		Websites.register(plugin().name(), TvBarrandovWebsite.class);
	}
}
