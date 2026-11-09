package sune.app.mediadown.index.scheduling;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import sune.app.mediadown.index.Arguments;
import sune.app.mediadown.index.Website;
import sune.app.mediadown.index.Websites;
import sune.app.mediadown.index.extract.ExtractionMode;
import sune.app.mediadown.index.extract.ExtractionResult;
import sune.app.mediadown.index.extract.Extractor;
import sune.app.mediadown.index.extract.WebsiteExtractNode;
import sune.app.mediadown.index.repository.DatasetMetaRepository;

@Component("job.process_websites")
public class ProcessWebsitesJob extends CoalescingJob {
	
	private static final Logger logger = LoggerFactory.getLogger(ProcessWebsitesJob.class);
	
	private final Arguments arguments;
	private final Extractor extractor;
	private final DatasetMetaRepository datasetMeta;
	
	private List<Website> websites;
	private ExtractionMode nextMode;
	
	public ProcessWebsitesJob(
		ApplicationArguments args,
		Extractor extractor,
		DatasetMetaRepository datasetMeta,
		@Value("${APP_INITIAL_RUN:normal}") String initialRun
	) {
		this.arguments = Arguments.parse(args.getSourceArgs());
		this.extractor = extractor;
		this.datasetMeta = datasetMeta;
		this.nextMode = ExtractionMode.of(initialRun);
	}
	
	// The Website list must be created after this component's construction due to
	// the plugins being loaded later (and thus the possible Website registration).
	private final List<Website> websites() {
		List<Website> websites;
		if((websites = this.websites) == null) {
			Set<String> names = Stream.of(arguments.getValue("websites", "").split(","))
				.filter(Predicate.not(String::isBlank))
				.map(String::strip)
				.collect(Collectors.toCollection(LinkedHashSet::new));
			
			List<Website> allWebsites = Websites.all();
			this.websites = websites = (
				names.isEmpty()
					? allWebsites
					: allWebsites.stream().filter((w) -> names.contains(w.name())).toList()
			);
		}
		
		return websites;
	}
	
	private final void updateMetadata() {
		int version = datasetMeta.bump();
		logger.info("Metadata updated: version={}", version);
	}
	
	@Override
	protected void execute() throws Exception {
		List<Website> websites = websites();
		
		logger.info(
			"Websites: {}",
			String.join(", ", websites.stream().map(Website::name).toArray(String[]::new))
		);
		
		ExtractionMode mode = nextMode;
		nextMode = ExtractionMode.NORMAL;
		logger.info("Mode: {}", mode);
		
		for(Website website : websites) {
			extractor.addNode(new WebsiteExtractNode(website));
		}
		
		ExtractionResult result;
		extractor.context().mode(mode);
		
		try {
			result = extractor.process();
		} finally {
			extractor.context().mode(ExtractionMode.NORMAL);
		}
		
		logger.info(
			"Extraction finished: processed={}, failures={}, interrupted={}",
			result.processed(), result.failures(), result.interrupted()
		);
		
		int changes = extractor.context().changeCount();
		
		if(changes > 0) {
			logger.info("Dataset changed ({} changes)", changes);
			extractor.context().doTransaction(this::updateMetadata);
		} else {
			logger.info("Dataset not changed, metadata will not be updated");
		}
	}
}
