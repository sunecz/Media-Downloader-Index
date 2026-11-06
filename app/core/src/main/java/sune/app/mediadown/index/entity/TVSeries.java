package sune.app.mediadown.index.entity;

import java.time.LocalDate;

public class TVSeries extends AbstractProgram {
	
	private LocalDate startDate;
	private LocalDate endDate;
	private Integer numberOfSeasons;
	
	@Override
	public ProgramType type() {
		return ProgramType.TV_SERIES;
	}
	
	public void startDate(LocalDate startDate) {
		this.startDate = startDate;
	}
	
	public void endDate(LocalDate endDate) {
		this.endDate = endDate;
	}
	
	public void numberOfSeasons(Integer numberOfSeasons) {
		this.numberOfSeasons = numberOfSeasons;
	}
	
	public LocalDate startDate() {
		return startDate;
	}
	
	public LocalDate endDate() {
		return endDate;
	}
	
	public Integer numberOfSeasons() {
		return numberOfSeasons;
	}
}
