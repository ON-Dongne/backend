package com.ondongne.alert.sync;

import com.ondongne.alert.domain.SyncCounts;

/** 수집기가 한 번의 호출에서 건수를 세는 도우미. */
final class CollectorSupport {

	private CollectorSupport() {
	}

	static final class Tally {

		int received;

		int matched;

		int created;

		int updated;

		int skippedReleased;

		int skippedInvalid;

		int missed;

		void add(CollectedAlertUpserter.Outcome outcome) {
			switch (outcome) {
				case CREATED -> this.created++;
				case UPDATED -> this.updated++;
				case SKIPPED_RELEASED -> this.skippedReleased++;
				case SKIPPED_INVALID -> this.skippedInvalid++;
				case OUT_OF_RANGE -> {
				}
			}
		}

		SyncCounts counts() {
			return new SyncCounts(this.received, this.matched, this.created, this.updated, this.skippedReleased, this.missed,
					this.skippedInvalid);
		}

	}

}
