const assert = require("node:assert/strict");
const { spawn } = require("node:child_process");
const { randomBytes } = require("node:crypto");
const { mkdtemp, readFile, rm } = require("node:fs/promises");
const { createServer } = require("node:net");
const { tmpdir } = require("node:os");
const { basename, dirname, join, resolve } = require("node:path");

const widths = [320, 375, 390, 412, 430, 768, 1024, 1366, 1920];
const routes = ["/dashboard", "/finance", "/supplier-payables", "/stock-lots", "/inventory-loss",
    "/audits", "/daily-closing", "/notifications", "/inventory/new", "/remittances"];
const delay = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function eventually(check, description, timeout = 120000) {
    const deadline = Date.now() + timeout;
    while (Date.now() < deadline) {
        try {
            const result = await check();
            if (result) return result;
        } catch {
            // Startup and navigation may interrupt individual polls.
        }
        await delay(150);
    }
    throw new Error(description);
}

async function unusedPort() {
    const server = createServer();
    await new Promise((resolve, reject) => server.listen(0, "127.0.0.1", resolve).once("error", reject));
    const port = server.address().port;
    await new Promise((resolve) => server.close(resolve));
    return port;
}

async function connect(url) {
    const ws = new WebSocket(url);
    await new Promise((resolve, reject) => {
        ws.addEventListener("open", resolve, { once: true });
        ws.addEventListener("error", reject, { once: true });
    });
    const pending = new Map();
    let next = 0;
    ws.addEventListener("message", ({ data }) => {
        const message = JSON.parse(data);
        const request = pending.get(message.id);
        if (!request) return;
        pending.delete(message.id);
        clearTimeout(request.timeout);
        if (message.error) request.reject(new Error(message.error.message));
        else request.resolve(message.result);
    });
    return {
        close: () => ws.close(),
        call(method, params = {}) {
            const id = ++next;
            return new Promise((resolve, reject) => {
                const timeout = setTimeout(() => {
                    pending.delete(id);
                    reject(new Error(method + " timed out"));
                }, 7000);
                pending.set(id, { resolve, reject, timeout });
                ws.send(JSON.stringify({ id, method, params }));
            });
        },
    };
}

async function main() {
    const [artifact, chromium] = process.argv.slice(2);
    assert(artifact && chromium, "Use node tools/test-erp-layout.cjs <SmartStock JAR> <Chromium executable>");
    const scratch = await mkdtemp(join(tmpdir(), "smartstock-layout-"));
    const port = await unusedPort();
    const base = "http://127.0.0.1:" + port;
    const password = randomBytes(24).toString("hex");
    let server;
    let browser;
    let cdp;
    let bootOutput = "";
    try {
        const java = process.env.JAVA_HOME ? join(process.env.JAVA_HOME, "bin", "java") : "java";
        const appEnv = { PATH: process.env.PATH, SystemRoot: process.env.SystemRoot, TEMP: scratch,
            TMP: scratch, SMARTSTOCK_ADMIN_PASSWORD: password, SMARTSTOCK_DB_USER: "sa",
            SMARTSTOCK_DB_PASSWORD: "" };
        server = spawn(java, ["-jar", resolve(artifact), "--server.address=127.0.0.1", "--server.port=" + port,
            "--spring.datasource.url=jdbc:h2:mem:layout;DB_CLOSE_DELAY=-1",
            "--spring.jpa.hibernate.ddl-auto=create-drop", "--spring.sql.init.mode=never",
            "--smartstock.migration.enabled=false"], { cwd: scratch, env: appEnv, stdio: ["ignore", "pipe", "pipe"] });
        server.stdout.on("data", (data) => { bootOutput = (bootOutput + data).slice(-7000); });
        server.stderr.on("data", (data) => { bootOutput = (bootOutput + data).slice(-7000); });
        try {
            await eventually(async () => (await fetch(base + "/login", { signal: AbortSignal.timeout(5000) })).ok,
                "Isolated SmartStock failed to start.");
        } catch (error) {
            throw new Error(error.message + "\n" + bootOutput);
        }
        browser = spawn(resolve(chromium), ["--headless=new", "--disable-gpu", "--no-first-run",
            "--no-proxy-server", "--disable-background-networking", "--remote-debugging-port=0", "--user-data-dir=" + join(scratch, "chrome"), "about:blank"],
        { cwd: scratch, stdio: "ignore" });
        const debugPort = await eventually(async () => (await readFile(join(scratch, "chrome", "DevToolsActivePort"),
            "utf8")).split("\n")[0], "Chromium did not open a debugging endpoint.");
        const tab = await eventually(async () => {
            const tabs = await (await fetch("http://127.0.0.1:" + debugPort + "/json/list")).json();
            return tabs.find((target) => target.type === "page" && target.url === "about:blank");
        }, "Chromium did not expose an empty page target.");
        cdp = await connect(tab.webSocketDebuggerUrl);

        const evaluate = async (expression) => {
            const result = await cdp.call("Runtime.evaluate", { expression, returnByValue: true });
            if (result.exceptionDetails) throw new Error("Browser check could not evaluate page state.");
            return result.result.value;
        };
        const navigate = async (path) => {
            const expected = new URL(path, base);
            const result = await cdp.call("Page.navigate", { url: expected.href });
            assert(!result.errorText, "Chromium navigation failed for " + path + ": " + result.errorText);
            try {
                await eventually(() => evaluate("location.pathname === " + JSON.stringify(expected.pathname)
                    + " && document.readyState === 'complete'"), "Page did not load: " + path, 12000);
            } catch (error) {
                const page = await evaluate("({ url: location.href, state: document.readyState, title: document.title })");
                throw new Error(error.message + " (" + JSON.stringify(page) + ")");
            }
        };
        await navigate("/login");
        await evaluate(`(() => {
            const form = document.querySelector("input[name=password]").form;
            form.elements.username.value = "admin";
            form.elements.password.value = ${JSON.stringify(password)};
            form.requestSubmit();
        })()`);
        await eventually(() => evaluate("location.pathname !== '/login' && document.readyState === 'complete'"),
            "Fixture admin could not sign in.");
        const failures = [];
        let checks = 0;
        for (const width of widths) {
            await cdp.call("Emulation.setDeviceMetricsOverride", {
                width, height: 900, deviceScaleFactor: 1, mobile: false,
            });
            for (const path of routes) {
                await navigate(path);
                const layout = await evaluate(`({
                    width: document.documentElement.clientWidth,
                    scroll: document.documentElement.scrollWidth,
                    heading: document.querySelector("main h1, main h2")?.textContent.trim(),
                    error: /Whitelabel Error Page|Internal Server Error/.test(document.body.textContent),
                })`);
                checks++;
                if (layout.error || !layout.heading || layout.scroll > layout.width + 1) {
                    failures.push(`${width}px ${path}: ${JSON.stringify(layout)}`);
                }
            }
        }
        assert.equal(failures.length, 0, failures.join("\n"));
        console.log(`SmartStock layout passed ${checks} checks across ${widths.length} viewport widths.`);
    } finally {
        cdp?.close();
        for (const child of [browser, server]) {
            if (child && child.exitCode === null) {
                child.kill();
                await Promise.race([new Promise((resolve) => child.once("exit", resolve)), delay(3000)]);
            }
        }
        if (dirname(resolve(scratch)) === resolve(tmpdir()) && basename(scratch).startsWith("smartstock-layout-")) {
            await rm(scratch, { recursive: true, force: true, maxRetries: 5 });
        }
    }
}

main().catch((error) => {
    console.error(error.message);
    process.exitCode = 1;
});
