package sune.app.mediadown.index.plugin.stvr;

import sune.app.mediadown.index.Websites;
import sune.app.mediadown.index.plugin.Plugin;
import sune.app.mediadown.index.plugin.PluginBase;

@Plugin(
	name    = "stvr",
	title   = "STVR",
	version = "0.0.1",
	author  = "Sune"
)
public class StvrPlugin extends PluginBase {

	@Override
	public void initialize() throws Exception {
		Websites.register(plugin().name(), StvrWebsite.class);
	}
}
