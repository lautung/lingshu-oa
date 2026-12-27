package com.lautung.lingshu.oa.model.base;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BaseEntityTest {

    private static final class SampleEntity extends BaseEntity {
    }

    @Test
    void paramDefaultsToUnmodifiableEmptyMapAndCopiesDefensivelyOnSet() {
        SampleEntity entity = new SampleEntity();
        assertTrue(entity.getParam().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> entity.getParam().put("a", 1));

        Map<String, Object> source = new HashMap<>();
        source.put("a", 1);
        entity.setParam(source);
        source.put("b", 2);

        assertEquals(Map.of("a", 1), entity.getParam());
        assertThrows(UnsupportedOperationException.class, () -> entity.getParam().put("c", 3));

        entity.setParam(null);
        assertTrue(entity.getParam().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> entity.getParam().put("d", 4));
    }

    @Test
    void paramIsExcludedFromEqualsAndHashCode() {
        SampleEntity first = new SampleEntity();
        first.setId(42L);
        first.setParam(Map.of("k", "v1"));

        SampleEntity second = new SampleEntity();
        second.setId(42L);
        second.setParam(Map.of("k", "v2"));

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }
}
