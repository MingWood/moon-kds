// Durable event log on SQLite, behind a tiny SQL interface (SqlDb). Android supplies an
// android.database.sqlite implementation; JdbcSqlDb (java.sql only) serves the JVM and tests.
// The xerial driver is a runtime choice, so it is not a compile dependency of this module.
dependencies {
    "api"(project(":core:sync"))
    "testRuntimeOnly"("org.xerial:sqlite-jdbc:3.47.1.0")
    "testImplementation"(testFixtures(project(":core:sync")))
    "testImplementation"(project(":core:state"))
}
