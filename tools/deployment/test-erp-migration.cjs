const assert = require("node:assert/strict");
const { spawn, spawnSync } = require("node:child_process");
const { randomBytes } = require("node:crypto");
const { chmod, copyFile, mkdtemp, realpath, stat } = require("node:fs/promises");
const { createServer } = require("node:net");
const { tmpdir } = require("node:os");
const { basename, isAbsolute, join, relative, resolve, sep } = require("node:path");

async function port() {
    const server = createServer();
    await new Promise((done, fail) => server.listen(0, "127.0.0.1", done).once("error", fail));
    const result = server.address().port;
    await new Promise((done) => server.close(done));
    return result;
}

async function launch(java, artifact, cwd, url, ddl, env, extraArgs = []) {
    const listen = await port();
    const app = spawn(java, ["-jar", artifact, "--server.address=127.0.0.1", "--server.port=" + listen,
        "--spring.datasource.url=" + url, "--spring.jpa.hibernate.ddl-auto=" + ddl, "--spring.sql.init.mode=never",
        "--smartstock.migration.enabled=false", ...extraArgs], { cwd, env, stdio: ["ignore", "pipe", "pipe"] });
    let output = "";
    app.stdout.on("data", (value) => { output += value; });
    app.stderr.on("data", (value) => { output += value; });
    try {
        const deadline = Date.now() + 120000;
        while (Date.now() < deadline && app.exitCode === null) {
            try {
                if ((await fetch("http://127.0.0.1:" + listen + "/login", { signal: AbortSignal.timeout(1000) })).ok) {
                    return;
                }
            } catch {
                // The application is still starting.
            }
            await new Promise((done) => setTimeout(done, 250));
        }
        const schemaError = output.match(/Schema-validation: (?:missing (?:table|column) \[[\w.$]+\](?: in table \[[\w.$]+\])?|wrong column type encountered in column \[[\w.$]+\] in table \[[\w.$]+\])/);
        throw new Error("Application did not start in " + ddl + " mode: " + basename(artifact)
            + (schemaError ? "\n" + schemaError[0] : ""));
    } finally {
        if (app.exitCode === null) {
            const exited = new Promise((done) => app.once("exit", done));
            app.kill();
            await exited;
        }
    }
}

async function main() {
    const args = process.argv.slice(2);
    const snapshotIndex = args.indexOf("--snapshot");
    const snapshotPath = snapshotIndex < 0 ? null : args.splice(snapshotIndex, 2)[1];
    const [priorPath, candidatePath, driverPath, failedPath] = args;
    assert(priorPath && candidatePath && driverPath && args.length <= 4 && (snapshotIndex < 0 || snapshotPath),
        "Use node tools/deployment/test-erp-migration.cjs <prior.jar> <candidate.jar> <h2.jar> [failed.jar] [--snapshot <closed-private.mv.db>]");
    const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME, "bin", "java") : "java";
    const prior = resolve(priorPath);
    const candidate = resolve(candidatePath);
    const driver = resolve(driverPath);
    const project = resolve(__dirname, "..", "..");
    const scratch = await mkdtemp(join(tmpdir(), "smartstock-erp-migration-"));
    await chmod(scratch, 0o700);
    const h2File = (name) => "jdbc:h2:file:" + join(scratch, name).replaceAll("\\", "/");
    const base = h2File("fixture");
    const env = { PATH: process.env.PATH, SystemRoot: process.env.SystemRoot,
        SMARTSTOCK_ADMIN_PASSWORD: randomBytes(24).toString("hex"),
        SMARTSTOCK_DB_USER: snapshotPath ? process.env.SMARTSTOCK_DB_USER : "sa",
        SMARTSTOCK_DB_PASSWORD: snapshotPath ? process.env.SMARTSTOCK_DB_PASSWORD : "",
        SMARTSTOCK_MAINTENANCE_JDBC_URL: base + ";IFEXISTS=TRUE" };
    assert(env.SMARTSTOCK_DB_USER && env.SMARTSTOCK_DB_PASSWORD !== undefined,
        "Supply the snapshot database credentials in the private environment.");
    const maintenance = join(__dirname, "H2ErpMaintenance.java");
    function run(args, extra = {}) {
        const result = spawnSync(java, ["-cp", driver, ...args], { cwd: scratch, env: { ...env, ...extra },
            encoding: "utf8", timeout: 120000 });
        assert.equal(result.status, 0, result.error?.message ?? result.stderr);
    }
    async function exportSchema(jar, name) {
        const sql = join(scratch, name + ".sql");
        await launch(java, jar, scratch, "jdbc:h2:mem:" + name, "none",
            { ...env, SMARTSTOCK_DB_USER: "sa", SMARTSTOCK_DB_PASSWORD: "",
                SPRING_DATASOURCE_USERNAME: "sa", SPRING_DATASOURCE_PASSWORD: "" }, [
                "--spring.jpa.properties.jakarta.persistence.schema-generation.database.action=none",
                "--spring.jpa.properties.jakarta.persistence.schema-generation.scripts.action=create",
                "--spring.jpa.properties.jakarta.persistence.schema-generation.scripts.create-target=" + sql,
            ]);
        assert((await stat(sql)).size > 0, "Schema export is empty.");
        run(["org.h2.tools.RunScript", "-url", h2File(name), "-user", "sa", "-script", sql]);
    }
    if (snapshotPath) {
        const source = await realpath(snapshotPath);
        const fromProject = relative(await realpath(project), source);
        assert((isAbsolute(fromProject) || fromProject.startsWith(".." + sep)) && source.endsWith(".mv.db")
                && (await stat(source)).isFile(), "Use a closed private .mv.db snapshot outside the repository.");
        await copyFile(source, join(scratch, "fixture.mv.db"));
    } else {
        await exportSchema(prior, "fixture");
        run([maintenance, "migrate", join(__dirname, "erp-migration-fixture.sql")]);
    }
    await exportSchema(candidate, "candidate_model");
    if (failedPath) {
        try {
            await launch(java, resolve(failedPath), scratch, base + ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r", "validate", env);
            assert.fail("The failed release unexpectedly accepted the unmigrated Phase 1 fixture.");
        } catch (failure) {
            const mismatch = failure.message.match(/Schema-validation: (missing (?:table|column) [^\r\n]+)/);
            if (!mismatch) throw failure;
            console.log("Failed release on original Phase 1 fixture: " + mismatch[1]);
        }
    }
    const archive = join(scratch, "before-migration.zip");
    run([maintenance, "backup", archive]);
    run(["org.h2.tools.Restore", "-file", archive, "-dir", scratch, "-db", "rehearsal"]);
    const shadowUrl = "jdbc:h2:file:" + join(scratch, "rehearsal").replaceAll("\\", "/") + ";IFEXISTS=TRUE";
    const migrations = ["2026-12-12_dcism_h2_erp_controls.sql", "2026-12-12_dcism_h2_erp_loss_domains.sql"];
    for (let attempt = 0; attempt < 2; attempt++) {
        for (const migration of migrations) {
            run([maintenance, "migrate", join(project, "database", "migrations", migration)],
                { SMARTSTOCK_MAINTENANCE_JDBC_URL: shadowUrl });
        }
    }
    const verifier = join(__dirname, "H2DeploymentMigration.java");
    const migrated = join(scratch, "rehearsal.mv.db");
    run([verifier, "compare", join(scratch, "fixture.mv.db"), migrated]);
    run([verifier, "compare-schema", join(scratch, "candidate_model.mv.db"), migrated]);
    await launch(java, prior, scratch, shadowUrl + ";ACCESS_MODE_DATA=r", "validate", env);
    if (failedPath) {
        await launch(java, resolve(failedPath), scratch, shadowUrl + ";ACCESS_MODE_DATA=r", "validate", env);
    }
    await launch(java, candidate, scratch, shadowUrl + ";ACCESS_MODE_DATA=r", "validate", env);
    console.log((snapshotPath ? "Private snapshot" : "Synthetic Phase 1 fixture") + " backed up, restored, migrated twice, checked for data preservation and candidate schema structure, and validated with all requested JARs.");
    console.log("Private rehearsal directory " + scratch);
}

main().catch((error) => { console.error(error.message); process.exitCode = 1; });
