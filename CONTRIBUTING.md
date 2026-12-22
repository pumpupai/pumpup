# Contributing to Pump Up

Thank you for contributing to Pump Up Community Edition.

## Ways to contribute

- **File an issue**: Report bugs, confusing errors, or docs gaps in [GitHub Issues](https://github.com/pumpupai/pumpup/issues) with clear reproduction steps.
- **Chat on Discord**: Ask questions or discuss ideas in [our Discord server](https://discord.gg/tnnZEV8wa).
- **Start a discussion**: Propose features or ask questions in [GitHub Discussions](https://github.com/pumpupai/pumpup/discussions).
- **Open a pull request**: Small, focused PRs are welcome. For larger changes, open an issue or discussion first so we can align on the approach.
- **Report security issues privately**: Do not open public issues for vulnerabilities — see [SECURITY.md](./SECURITY.md).

## Development

Setup and the build commands are in the [README](./README.md#build-from-source). Run every command through a mise task. Conventions for code and for coding agents are in [AGENTS.md](./AGENTS.md).

Before you open a pull request, run the tests for what you changed:

```bash
mise run //backend:test
mise run //frontend:test
```

## Pull requests

- CI must be green before we merge. The backend and frontend tests run only when their files change. Pull requests from forks run the core and community edition tests only.
- We squash-merge.
- You must sign the [Contributor License Agreement](./CLA.md). A bot asks for it on your first pull request.

## License

Pump Up is licensed under the [Business Source License 1.1](./LICENSE). Your contributions are licensed to Applet Labs Inc. under the [CLA](./CLA.md).
