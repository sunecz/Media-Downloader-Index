package sune.app.mediadown.index.plugin.tvprimadoma;

import sune.app.mediadown.index.Websites;
import sune.app.mediadown.index.plugin.Plugin;
import sune.app.mediadown.index.plugin.PluginBase;

@Plugin(
	name    = "tvprimadoma",
	title   = "Primadoma.tv",
	version = "0.0.1",
	author  = "Sune"
)
public class TvPrimaDomaPlugin extends PluginBase {
	
	@Override
	public void initialize() throws Exception {
		Websites.register(plugin().name(), TvPrimaDomaWebsite.class);
	}
}
