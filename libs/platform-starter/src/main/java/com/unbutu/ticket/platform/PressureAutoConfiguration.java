package com.unbutu.ticket.platform;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/** Log "NGHẼN" – bật cho MỌI service, kể cả gateway (WebFlux). Tắt: {@code platform.pressure.enabled=false}. */
@AutoConfiguration(after = PlatformAutoConfiguration.class)
@ConditionalOnProperty(name = "platform.pressure.enabled", havingValue = "true", matchIfMissing = true)
public class PressureAutoConfiguration {

    @Bean
    JvmPressureMonitor jvmPressureMonitor(ObjectProvider<JvmPressureMonitor.Check> checks) {
        return new JvmPressureMonitor(checks.orderedStream().toList());
    }
}
