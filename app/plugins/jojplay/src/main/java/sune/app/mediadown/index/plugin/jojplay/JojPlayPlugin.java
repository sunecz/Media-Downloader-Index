package sune.app.mediadown.index.plugin.jojplay;

import sune.app.mediadown.index.Websites;
import sune.app.mediadown.index.plugin.Plugin;
import sune.app.mediadown.index.plugin.PluginBase;

@Plugin(
	name    = "jojplay",
	title   = "JOJ Play",
	version = "0.0.1",
	author  = "Sune"
)
public class JojPlayPlugin extends PluginBase {
	
	@Override
	public void initialize() throws Exception {
		Websites.register(plugin().name(), JojPlayWebsite.class);
	}
}
