// CI only: Maven Central rate-limits shared runner addresses (HTTP 429),
// so point every Central repository at Google's official mirror.
val mirror = "https://maven-central.storage-download.googleapis.com/maven2/"
fun RepositoryHandler.useMirror() {
    all {
        if (this is MavenArtifactRepository && url.toString().startsWith("https://repo.maven.apache.org")) {
            setUrl(mirror)
        }
    }
}
settingsEvaluated {
    pluginManagement.repositories.useMirror()
    dependencyResolutionManagement.repositories.useMirror()
}
allprojects {
    buildscript.repositories.useMirror()
    repositories.useMirror()
}
