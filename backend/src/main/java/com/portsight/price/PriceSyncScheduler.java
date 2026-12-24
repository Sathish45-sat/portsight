package com.portsight.price;

import com.portsight.entity.AssetType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class PriceSyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(PriceSyncScheduler.class);

    private final PriceSyncService priceSyncService;
    private final boolean startupCatchupEnabled;
    private final AtomicBoolean syncInProgress = new AtomicBoolean(false);

    public PriceSyncScheduler(
            PriceSyncService priceSyncService,
            @Value("${app.price-sync.startup-catchup-enabled:true}") boolean startupCatchupEnabled) {
        this.priceSyncService = priceSyncService;
        this.startupCatchupEnabled = startupCatchupEnabled;
    }

    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void runStartupCatchUp() {
        if (!startupCatchupEnabled) {
            return;
        }
        if (!syncInProgress.compareAndSet(false, true)) {
            log.info("Skipping startup price catch-up because a sync run is already in progress");
            return;
        }
        try {
            log.info("Running async startup stale-price catch-up sync");
            priceSyncService.syncAllStale();
        } catch (Exception ex) {
            log.warn("Startup catch-up price sync finished with warning: {}", ex.getMessage());
        } finally {
            syncInProgress.set(false);
        }
    }

    /**
     * Stocks: Mon-Fri 09:15-15:45 IST every 15 minutes, plus market close run at 16:00 IST.
     */
    @Scheduled(cron = "0 */15 9-15 * * MON-FRI", zone = "Asia/Kolkata")
    public void syncStocksMarketHours() {
        runGuarded(() -> priceSyncService.syncByAssetType(AssetType.STOCK), "stock market-hours sync");
    }

    @Scheduled(cron = "0 0 16 * * MON-FRI", zone = "Asia/Kolkata")
    public void syncStocksPostClose() {
        runGuarded(() -> priceSyncService.syncByAssetType(AssetType.STOCK), "stock post-close sync");
    }

    /**
     * Mutual funds: primary evening NAV sync (22:00 IST) and late retry (23:30 IST) before 00:15 snapshot.
     */
    @Scheduled(cron = "0 0 22 * * *", zone = "Asia/Kolkata")
    public void syncMutualFundsEvening() {
        runGuarded(() -> priceSyncService.syncByAssetType(AssetType.MUTUAL_FUND), "mutual fund evening sync");
    }

    @Scheduled(cron = "0 30 23 * * *", zone = "Asia/Kolkata")
    public void syncMutualFundsLateRetry() {
        runGuarded(() -> priceSyncService.syncByAssetType(AssetType.MUTUAL_FUND), "mutual fund late retry sync");
    }

    boolean isSyncInProgress() {
        return syncInProgress.get();
    }

    private void runGuarded(Runnable action, String jobName) {
        if (!syncInProgress.compareAndSet(false, true)) {
            log.info("Skipping {} because another sync run is currently active", jobName);
            return;
        }
        try {
            action.run();
        } catch (Exception ex) {
            log.warn("{} failed gracefully: {}", jobName, ex.getMessage());
        } finally {
            syncInProgress.set(false);
        }
    }
}
