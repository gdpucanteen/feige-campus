package com.feige.common.utils;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class SnowflakeIdGeneratorTest {

    @Test
    void nextId_isPositiveAndEncodesConfiguredMachineId() {
        long id = SnowflakeIdGenerator.nextId();

        assertTrue(id > 0);
        assertEquals(1L, (id >> 12) & 0x3ffL);
        String idText = SnowflakeIdGenerator.nextIdStr();
        assertEquals(Long.toString(Long.parseLong(idText)), idText);
        assertTrue(Long.parseLong(idText) > id);
    }

    @Test
    void nextId_generatesIncreasingValuesWithinProcess() {
        long previous = SnowflakeIdGenerator.nextId();
        for (int i = 0; i < 500; i++) {
            long current = SnowflakeIdGenerator.nextId();
            assertTrue(current > previous, "IDs must increase: " + previous + " then " + current);
            previous = current;
        }
    }

    @Test
    void nextId_isUniqueWhenCalledConcurrently() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            List<Callable<Long>> tasks = new ArrayList<>();
            for (int i = 0; i < 800; i++) {
                tasks.add(SnowflakeIdGenerator::nextId);
            }
            List<Future<Long>> futures = executor.invokeAll(tasks);
            List<Long> ids = new ArrayList<>();
            for (Future<Long> future : futures) {
                ids.add(future.get());
            }
            assertEquals(ids.size(), ids.stream().distinct().count());
            assertEquals(800, Collections.unmodifiableList(ids).size());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void nextId_recoversFromClockMovingBackwards() throws Exception {
        long previous = (long) ReflectionTestUtils.getField(SnowflakeIdGenerator.class, "lastTimestamp");
        long future = System.currentTimeMillis() + 2;
        ReflectionTestUtils.setField(SnowflakeIdGenerator.class, "lastTimestamp", future);
        try {
            long id = SnowflakeIdGenerator.nextId();
            assertTrue(id > 0);
        } finally {
            ReflectionTestUtils.setField(SnowflakeIdGenerator.class, "lastTimestamp", previous);
        }
    }

    @Test
    void waitUntilNextMillis_returnsAfterProvidedTimestamp() {
        long before = System.currentTimeMillis();
        long result = (long) ReflectionTestUtils.invokeMethod(
                SnowflakeIdGenerator.class, "waitUntilNextMillis", before);
        assertTrue(result > before);
    }
}
