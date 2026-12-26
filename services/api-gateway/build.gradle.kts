plugins {
    id("ticket.spring-service-conventions")
}

dependencies {
    implementation(project(":libs:platform-starter"))   // log "NGHẼN" (phần servlet không bật ở WebFlux)
    implementation(libs.spring.cloud.starter.gateway.server.webflux)
    implementation(libs.spring.boot.starter.cache)   // LocalResponseCache (CAP-5) cần cache abstraction + Caffeine
    implementation(libs.caffeine)
}
