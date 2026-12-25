<p align="center"><img src="docs/assets/banner.png" alt="casana: Command-line tool for managing Asana tasks, projects and comments from your terminal" width="880"></p>

<p align="center"><strong>Command-line tool for managing Asana tasks, projects and comments from your terminal</strong></p>

<p align="center"><a href="https://github.com/conao3/clojure-casana/stargazers"><img src="https://img.shields.io/github/stars/conao3/clojure-casana?style=flat" alt="GitHub stars"></a></p>

<p align="center"><a href="#setup">Setup</a> | <a href="#usage">Usage</a> | <a href="#development">Development</a> | <a href="#configuration">Configuration</a></p>

<h1>casana</h1>

A Clojure CLI tool for Asana. Provides an AWS CLI-style interface: `casana <resource> <action> [options]`.

The name `casana` combines `c` (for Clojure) and `Asana`.

## Setup

```bash
nix develop   # enter dev environment (JDK, Clojure, cljstyle, clj-kondo)
```

Initial configuration:

```bash
make ARGS="configure" run
# Asana Access Token: ****
# Default Workspace GID (optional): 123456789
# Browser Cookie String (optional, for GitHub PR widgets):
```

Press Enter to keep the current value of a setting. A profile must have an access token, and the workspace GID must contain only digits.

Generate a Personal Access Token at Asana → Profile → My Settings → Apps → Manage Developer Apps.

To find your Workspace GID, open any project in Asana and check the URL:

```
https://app.asana.com/0/{workspace_gid}/{project_gid}
```

Or run `casana workspaces list` after setting your access token.

## Usage

```bash
# Workspaces
casana workspaces list

# Users
casana users list [--workspace <gid>]

# Projects
casana projects list [--workspace <gid>]
casana projects get --gid <gid>

# Sections
casana sections list --project <gid>
casana sections get --gid <gid>

# Tasks
casana tasks list (--project <gid> | --section <gid> | --assignee <gid|me>) [--completed-since <timestamp|now>]
casana tasks get --gid <gid>
casana tasks create --name <name> [--project <gid>] [--section <gid>] [--notes <text>] [--due <date>] [--assignee <gid|me>]
casana tasks update --gid <gid> [--name <name>] [--notes <text>] [--due <date>] [--assignee <gid|me>] [--dependencies <gid,...>] [--field <name=value>]
casana tasks complete --gid <gid>
casana tasks move --gid <gid> --section <gid>
casana tasks delete --gid <gid>

# Comments
casana comments list --task <gid>
casana comments create --task <gid> --text <text>

# Attachments (external links, e.g. GitHub PRs)
casana attachments list --task <gid>
casana attachments create --task <gid> --url <url> [--name <name>]
casana attachments delete --gid <gid>
casana attachments link-github-pr --task <gid> --url <pull-request-url>
```

`attachments link-github-pr` adds a GitHub pull request widget to a task. It needs the `ticket` and `auth_token` cookies of a signed-in Asana browser session: paste the browser's `Cookie` header value when `casana configure` asks for it.

Write a value that starts with a hyphen as `--option=value` (e.g. `--name=--draft`).

For `tasks list`, choose a project, a section, or an assignee. A project and a section cannot be combined. You can add an assignee filter to a project or section, but any assignee filter also needs a workspace, supplied by `--workspace` or the selected profile. `--assignee` accepts a user GID or `me` (the authenticated user). Use `casana users list` to find user GIDs.

`--completed-since now` shows incomplete tasks only. An ISO 8601 timestamp with a time zone (e.g. `2026-01-01T00:00:00Z`) includes incomplete tasks and tasks completed since that timestamp. Omit the option to leave completion status unfiltered.

```bash
casana tasks list --assignee me --completed-since now
casana tasks list --project 123456 --completed-since 2026-01-01T00:00:00Z --output json
```

List commands follow all available Asana pages before printing. If a page fails, the command exits without printing a partial list.

`--dependencies` accepts comma-separated task GIDs (e.g. `--dependencies gid1,gid2`). Pass an empty string to clear all dependencies. Unchanged dependencies are left in place.

`--field` accepts `name=value` to set a custom field by name (e.g. `--field "GitHub=https://..."`). Pass an empty value to clear the field (e.g. `--field "GitHub="`).

### Global options

| Option | Default | Description |
|---|---|---|
| `--output json\|table\|text` | `table` | Output format |
| `--profile <name>` | `default` | Configuration profile |
| `--workspace <gid>` | - | Workspace GID (overrides config file) |
| `--help`, `-h` | - | Show help for the selected command |

Place global options before or after the command. `--output text` emits tab-separated rows with no header. Table and text output escapes backslashes, control characters (including tabs, newlines and terminal escape sequences) and Unicode line separators in values. For `tasks get`, JSON and table output include custom fields and attachments; text prints just the task row. Move and delete commands return a status object in JSON mode.

Errors go to stderr. Exit status `0` means success, `2` means invalid command-line usage, and `1` means the command could not complete. Rate-limited reads honor a valid `Retry-After` of up to 30 seconds total, with at most two retries. Writes are never automatically retried. When `tasks create` or `tasks update` fails after part of its work is applied, the error names the task GID and the changes already made.

## Development

```bash
make run ARGS="tasks list --help"              # show command options without making an API request
make test                                      # run tests (kaocha)
make check                                     # fmt + lint
make fmt                                       # format with cljstyle
make lint                                      # lint with clj-kondo
make build                                     # build uberjar (target/casana.jar)
make clean                                     # remove build artifacts
```

## Configuration

Stored at `~/.config/casana/<profile>.edn` (default: `~/.config/casana/default.edn`):

```edn
{:access-token "your-token"
 :workspace "123456789"}
```

`casana configure` makes the profile readable and writable only by its owner. The optional `:ticket` and `:session-auth-token` keys hold the browser cookies used by `attachments link-github-pr`.

Multiple profiles:

```bash
casana --profile work tasks list
casana --profile personal tasks list
```
