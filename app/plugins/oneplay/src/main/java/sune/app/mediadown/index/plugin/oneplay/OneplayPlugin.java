package sune.app.mediadown.index.plugin.oneplay;

import sune.app.mediadown.index.Websites;
import sune.app.mediadown.index.plugin.Plugin;
import sune.app.mediadown.index.plugin.PluginBase;

@Plugin(
	name    = "oneplay",
	title   = "Oneplay",
	version = "0.0.1",
	author  = "Sune"
)
public class OneplayPlugin extends PluginBase {
	
	@Override
	public void initialize() throws Exception {
		Websites.register(plugin().name(), OneplayWebsite.class);
	}
}
