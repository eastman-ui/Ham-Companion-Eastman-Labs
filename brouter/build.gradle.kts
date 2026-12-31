// BRouter's offline route finder, unchanged. See README.md.
plugins { `java-library` }

tasks.withType<JavaCompile>().configureEach { options.release = 11; options.encoding = "UTF-8" }
