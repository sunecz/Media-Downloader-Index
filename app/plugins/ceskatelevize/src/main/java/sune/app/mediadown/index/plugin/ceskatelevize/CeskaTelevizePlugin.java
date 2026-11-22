package sune.app.mediadown.index.plugin.ceskatelevize;

import sune.app.mediadown.index.Websites;
import sune.app.mediadown.index.plugin.Plugin;
import sune.app.mediadown.index.plugin.PluginBase;

@Plugin(
	name    = "ceskatelevize",
	title   = "Česká televize",
	version = "0.0.1",
	author  = "Sune"
)
public class CeskaTelevizePlugin extends PluginBase {
	
	@Override
	public void initialize() throws Exception {
		Websites.register(plugin().name(), CeskaTelevizeWebsite.class);
	}
}
