package sune.app.mediadown.index.plugin.tncz;

import sune.app.mediadown.index.Websites;
import sune.app.mediadown.index.plugin.Plugin;
import sune.app.mediadown.index.plugin.PluginBase;

@Plugin(
	name    = "tncz",
	title   = "TN.cz",
	version = "0.0.1",
	author  = "Sune"
)
public class TnCzPlugin extends PluginBase {
	
	@Override
	public void initialize() throws Exception {
		Websites.register(plugin().name(), TnCzWebsite.class);
	}
}
