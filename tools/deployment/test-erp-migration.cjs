const assert = require("node:assert/strict");
const { spawn, spawnSync } = require("node:child_process");
const { randomBytes } = require("node:crypto");
const { mkdtemp, readFile, writeFile } = require("node:fs/promises");
const { createServer } = require("node:net");
const { tmpdir } = require("node:os");
const { join, resolve } = require("node:path");

async function port() {
    const server = createServer();
    await new Promise((done, fail) => server.listen(0, "127.0.0.1", done).once("error", fail));
    const result = server.address().port;
    await new Promise((done) => server.close(done));
    return result;
}

async function launch(java, artifact, cwd, url, ddl, env) {
    const listen = await port();
    const app = spawn(java, ["-jar", artifact, "--server.address=127.0.0.1", "--server.port=" + listen,
        "--spring.datasource.url=" + url, "--spring.jpa.hibernate.ddl-auto=" + ddl, "--spring.sql.init.mode=never",
        "--smartstock.migration.enabled=false"], { cwd, env, stdio: ["ignore", "pipe", "pipe"] });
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
        throw new Error("Application did not start in " + ddl + " mode: " + artifact + "\n" + output.slice(-7000));
    } finally {
        if (app.exitCode === null) {
            const exited = new Promise((done) => app.once("exit", done));
            app.kill();
            await exited;
        }
    }
}

async function main() {
    const [priorPath, candidatePath, driverPath, failedPath] = process.argv.slice(2);
    assert(priorPath && candidatePath && driverPath,
        "Use node tools/deployment/test-erp-migration.cjs <prior.jar> <candidate.jar> <h2.jar> [failed.jar]");
    const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME, "bin", "java") : "java";
    const prior = resolve(priorPath);
    const candidate = resolve(candidatePath);
    const driver = resolve(driverPath);
    const project = resolve(__dirname, "..", "..");
    const scratch = await mkdtemp(join(tmpdir(), "smartstock-erp-migration-"));
    const base = "jdbc:h2:file:" + join(scratch, "fixture").replaceAll("\\", "/");
    const env = { PATH: process.env.PATH, SystemRoot: process.env.SystemRoot,
        SMARTSTOCK_ADMIN_PASSWORD: randomBytes(24).toString("hex"),
        SMARTSTOCK_DB_USER: "sa", SMARTSTOCK_DB_PASSWORD: "",
        SMARTSTOCK_MAINTENANCE_JDBC_URL: base + ";IFEXISTS=TRUE" };
    await launch(java, prior, scratch, base, "update", env);
    const maintenance = join(__dirname, "H2ErpMaintenance.java");
    function run(args, extra = {}) {
        const result = spawnSync(java, ["-cp", driver, ...args], { cwd: scratch, env: { ...env, ...extra },
            encoding: "utf8", timeout: 60000 });
        assert.equal(result.status, 0, result.error?.message ?? result.stderr ?? result.stdout);
    }
    const seed = join(scratch, "seed.sql");
    await writeFile(seed, "INSERT INTO supplier (code, name, active, created_at) VALUES ('ERP-REHEARSAL', 'Fixture Supplier', TRUE, CURRENT_TIMESTAMP);");
    run([maintenance, "migrate", seed]);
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
    const migration = join(project, "database", "migrations", "2026-12-12_dcism_h2_erp_controls.sql");
    for (let attempt = 0; attempt < 2; attempt++) {
        run([maintenance, "migrate", migration], { SMARTSTOCK_MAINTENANCE_JDBC_URL: shadowUrl });
    }
    run([join(__dirname, "H2DeploymentMigration.java"), "compare",
        join(scratch, "fixture.mv.db"), join(scratch, "rehearsal.mv.db")]);
    const snapshot = join(scratch, "restored.sql");
    run(["org.h2.tools.Script", "-url", shadowUrl, "-user", "sa", "-script", snapshot]);
    assert.match(await readFile(snapshot, "utf8"), /ERP-REHEARSAL/);
    await launch(java, prior, scratch, shadowUrl + ";ACCESS_MODE_DATA=r", "validate", env);
    if (failedPath) {
        await launch(java, resolve(failedPath), scratch, shadowUrl + ";ACCESS_MODE_DATA=r", "validate", env);
    }
    await launch(java, candidate, scratch, shadowUrl + ";ACCESS_MODE_DATA=r", "validate", env);
    console.log("Phase 1 fixture backed up, restored, migrated twice, compared for original record preservation, and validated with all requested application JARs.");
    console.log("Synthetic fixture directory " + scratch);
}

main().catch((error) => { console.error(error.message); process.exitCode = 1; });
