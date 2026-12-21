package com.bofa.payments.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.util.ClassUtils;

/** BOF-20: the commons-collections 3.x deserialization gadgets must not ship with payments-hub. */
class DeserializationGadgetClasspathTest {

    @Test
    void commonsCollections3IsNotOnTheClasspath() {
        assertThat(ClassUtils.isPresent("org.apache.commons.collections.functors.InvokerTransformer",
                getClass().getClassLoader())).isFalse();
    }
}
