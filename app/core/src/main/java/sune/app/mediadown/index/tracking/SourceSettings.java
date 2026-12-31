package sune.app.mediadown.index.tracking;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;

import sune.app.mediadown.index.db.tables.records.ClassStatsRecord;
import sune.app.mediadown.index.db.tables.records.SourceStatsRecord;
import sune.app.mediadown.index.tracking.RevisitPolicy.Limits;
import sune.app.mediadown.index.tracking.RevisitPolicy.Priors;

/**
 * A snapshot of a source's {@code source_stats} and {@code class_stats}.
 * <p>
 * Learned priors come from the class with at least {@link TrackedEntryRepository#MIN_SAMPLES}
 * samples, then its kind, then the defaults. Hand-set values come from the class, then its kind,
 * then the default.
 */
public final class SourceSettings {

	private final SourceStatsRecord source;
	private final Map<String, ClassStatsRecord> classes;

	public SourceSettings(SourceStatsRecord source, Map<String, ClassStatsRecord> classes) {
		this.source = Objects.requireNonNull(source);
		this.classes = Map.copyOf(classes);
	}

	private ClassStatsRecord sampled(String name) {
		ClassStatsRecord record = classes.get(name);
		return record != null && record.getSampleCount() >= TrackedEntryRepository.MIN_SAMPLES ? record : null;
	}

	public Priors priors(String entryClass, String kind) {
		ClassStatsRecord exact = sampled(entryClass);
		ClassStatsRecord ofKind = sampled(kind);

		Double lambda = exact != null && exact.getLambdaPrior() != null ? exact.getLambdaPrior()
			: ofKind != null && ofKind.getLambdaPrior() != null ? ofKind.getLambdaPrior()
			: null;
		Double trust = exact != null && exact.getTrustPrior() != null ? exact.getTrustPrior()
			: ofKind != null && ofKind.getTrustPrior() != null ? ofKind.getTrustPrior()
			: null;

		return new Priors(
			lambda != null && lambda > 0.0 ? lambda : RevisitPolicy.DEFAULT_LAMBDA,
			trust != null ? trust : RevisitPolicy.DEFAULT_TRUST
		);
	}

	/** @return the hand-set maximum interval of the class or its kind, or the default */
	public Duration iMax(String entryClass, String kind, Duration defaultMax) {
		ClassStatsRecord exact = classes.get(entryClass);

		if(exact != null && exact.getIMax() != null) {
			return exact.getIMax();
		}

		ClassStatsRecord ofKind = classes.get(kind);

		if(ofKind != null && ofKind.getIMax() != null) {
			return ofKind.getIMax();
		}

		return Objects.requireNonNull(defaultMax);
	}

	/** @return the hand-set hint miss weight of the class or its kind, or {@code 1} */
	public double hintMissWeight(String entryClass, String kind) {
		ClassStatsRecord exact = classes.get(entryClass);

		if(exact != null && exact.getHintMissWeight() != null) {
			return exact.getHintMissWeight();
		}

		ClassStatsRecord ofKind = classes.get(kind);

		if(ofKind != null && ofKind.getHintMissWeight() != null) {
			return ofKind.getHintMissWeight();
		}

		return 1.0;
	}

	/** @return the hand-set hint delay limit of the class or its kind, {@code null} if none */
	public Duration hintMaxDelay(String entryClass, String kind) {
		ClassStatsRecord exact = classes.get(entryClass);

		if(exact != null && exact.getHintMaxDelay() != null) {
			return exact.getHintMaxDelay();
		}

		ClassStatsRecord ofKind = classes.get(kind);
		return ofKind != null ? ofKind.getHintMaxDelay() : null;
	}

	/** @return the entry's hint trust */
	public double hintTrust(String entryClass, String kind, RevisitPolicy.Stats stats) {
		return RevisitPolicy.trust(stats, priors(entryClass, kind), hintMissWeight(entryClass, kind));
	}

	public Limits limits(String entryClass, String kind, Duration defaultMax) {
		return new Limits(n(), s(), iMin(), iMax(entryClass, kind, defaultMax));
	}

	public double n() {
		return source.getN();
	}

	public double s() {
		return source.getS();
	}

	public Duration iMin() {
		return source.getIMin();
	}

	public double budgetPerHour() {
		return source.getBudgetPerHour();
	}

	public int maxConcurrency() {
		return source.getMaxConcurrency();
	}

	public SourceStatsRecord source() {
		return source;
	}

	public Map<String, ClassStatsRecord> classes() {
		return classes;
	}
}
