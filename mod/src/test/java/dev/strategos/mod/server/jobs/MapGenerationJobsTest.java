package dev.strategos.mod.server.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class MapGenerationJobsTest {
    @Test
    void aSingleOffThreadWorkerKeepsOneQueuedJobAndPurgesCancelledWork() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (MapGenerationJobs jobs = new MapGenerationJobs()) {
            Future<Thread> running = jobs.submit(() -> {
                started.countDown();
                release.await();
                return Thread.currentThread();
            });
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            Future<Integer> cancelled = jobs.submit(() -> 1);
            assertThatThrownBy(() -> jobs.submit(() -> 2)).isInstanceOf(RejectedExecutionException.class);

            assertThat(cancelled.cancel(false)).isTrue();
            jobs.purge();
            Future<Integer> queued = jobs.submit(() -> 3);
            assertThat(queued.isDone()).isFalse();
            release.countDown();

            Thread worker = running.get(10, TimeUnit.SECONDS);
            assertThat(worker).isNotSameAs(Thread.currentThread());
            assertThat(worker.isDaemon()).isTrue();
            assertThat(queued.get(10, TimeUnit.SECONDS)).isEqualTo(3);
        }
    }

    @Test
    void closingInterruptsTheWorkerCancelsQueuedWorkAndRejectsNewJobs() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        MapGenerationJobs jobs = new MapGenerationJobs();
        Future<Integer> queued;
        try (jobs) {
            Future<Integer> running = jobs.submit(() -> {
                started.countDown();
                try {
                    new CountDownLatch(1).await();
                } catch (InterruptedException stop) {
                    interrupted.countDown();
                    throw stop;
                }
                return 1;
            });
            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(running.isDone()).isFalse();
            queued = jobs.submit(() -> 2);
        }
        assertThat(interrupted.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(queued.isCancelled()).isTrue();
        assertThat(jobs.isShutdown()).isTrue();
        assertThatThrownBy(() -> jobs.submit(() -> 3)).isInstanceOf(RejectedExecutionException.class);
    }
}
