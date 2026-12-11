dependencies {
    api(project(":api"))
    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)

    compileOnlyApi(libs.protocol)
    testImplementation(libs.protocol)

    compileOnly(libs.guava)

    compileOnly(libs.gson)
    testImplementation(libs.gson)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)

    implementation(libs.fastutil)

    implementation(libs.jackson.yaml)
}

tasks.test {
    useJUnitPlatform()
}
