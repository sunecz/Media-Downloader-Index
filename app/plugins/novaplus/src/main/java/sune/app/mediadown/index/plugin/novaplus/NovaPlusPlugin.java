package sune.app.mediadown.index.plugin.novaplus;

import sune.app.mediadown.index.Websites;
import sune.app.mediadown.index.plugin.Plugin;
import sune.app.mediadown.index.plugin.PluginBase;

@Plugin(
	name    = "novaplus",
	title   = "TV Nova",
	version = "0.0.1",
	author  = "Sune"
)
public class NovaPlusPlugin extends PluginBase {
	
	@Override
	public void initialize() throws Exception {
		Websites.register(plugin().name(), NovaPlusWebsite.class);
	}
}
