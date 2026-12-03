#!/usr/bin/env node

const { spawnSync } = require("node:child_process");
const { readFileSync, writeFileSync } = require("node:fs");
const { createRequire } = require("node:module");
const { dirname, resolve } = require("node:path");

function overridePacmanVersion(builder, configPath) {
    const metadataPath = resolve(dirname(configPath), "package.json");
    const { version } = JSON.parse(readFileSync(metadataPath, "utf8"));
    const prerelease = /^(\d+\.\d+\.\d+)-([0-9A-Za-z.-]+)(?:\+.*)?$/.exec(version);
    if (!prerelease) return;

    const [, release, suffix] = prerelease;
    // Pacman sorts a suffix below the bare release when a letter follows the patch directly.
    if (!/^[A-Za-z]/.test(suffix)) {
        throw new Error(`Cannot map ${version} to a Pacman prerelease with a letter after the patch`);
    }
    const packageVersion = release + suffix.replaceAll("-", "_");

    const { load, dump } = createRequire(resolve(builder))("js-yaml");
    const config = load(readFileSync(configPath, "utf8"));
    config.pacman.fpm = [...(config.pacman.fpm ?? []), "--version", packageVersion];
    writeFileSync(configPath, dump(config));
    console.log(`Pacman package version: ${packageVersion}`);
}

const args = process.argv.slice(2);
const configOption = args.indexOf("--config");
const configPath = configOption >= 0 ? args[configOption + 1] : undefined;
if (configPath?.endsWith("/pacman/electron-builder.yml")) {
    overridePacmanVersion(args[0], configPath);
}

const result = spawnSync(process.execPath, args, { stdio: "inherit" });
if (result.error) throw result.error;
process.exitCode = result.status ?? 1;
