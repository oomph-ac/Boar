// Boar's content for a platform whose players run the Bedrock client: the vanilla block, item and entity tables of each version, and the custom blocks and items of the packets that start a game.
dependencies {
    api(project(":common"))
    compileOnly(libs.protocol)
    implementation(libs.fastutil)
    implementation(libs.slf4j.api)

    testImplementation(libs.protocol)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
    testRuntimeOnly(libs.guava)
    testRuntimeOnly(libs.gson)
}

tasks.test {
    useJUnitPlatform()
}

// Writes the shared block table (BedrockBlockUnion) from the block tables on its classpath, which :blockdata:generateBedrockBlocks writes first.
tasks.register<JavaExec>("generateBedrockBlockUnion") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass = "ac.oomph.boarium.boar.blocks.BedrockBlockUnion"
    args("src/main/resources/ac/oomph/boarium/boar/blocks/bedrock_blocks.union.bin.gz")
}

tasks.named("processResources") {
    mustRunAfter(":blockdata:generateBedrockBlocks")
}

// The comments of this code came from boarium, which does not check them as javadoc. The checks that indra turns on come before these arguments, which turn them off again.
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgumentProviders.add(CommandLineArgumentProvider { listOf("-Xdoclint:-accessibility,-html,-reference,-syntax") })
}

tasks.withType<Javadoc>().configureEach {
    (options as StandardJavadocDocletOptions).addStringOption("Xdoclint:none", "-quiet")
}
