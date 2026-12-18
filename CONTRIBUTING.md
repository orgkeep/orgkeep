# Contributing to Orgkeep

Thank you for your interest in Orgkeep. It is a personal project, maintained in spare time: a review can take a few
days.

## Before you start

- **Small changes** (a typo, the docs, an obvious bug, a missing translation): open a pull request directly.
- **Larger changes** (a new feature, a change in the API or in what is written in Keycloak, a new screen, a change of
  look): open an issue first, to agree on the approach before you spend time on it.
- **Security vulnerabilities**: never in a public issue. Use *Report a vulnerability* in the *Security* tab of the
  repository, which keeps the report private (see [SECURITY.md](SECURITY.md)).

## Sign off your commits (DCO)

Orgkeep uses the [Developer Certificate of Origin](https://developercertificate.org) (DCO) instead of a contributor
license agreement. By signing off a commit, you certify that you wrote it, or that you have the right to submit it
under the license of the project.

Sign off each commit with `-s`:

```
git commit -s -m "Fix the quota cycle of a team"
```

Git adds a line with the name and email of your Git configuration, which must match the author of the commit:

```
Signed-off-by: Jane Doe <jane@example.com>
```

A check fails on the pull request if a commit is not signed off. To fix the last commit, `git commit --amend -s`; for
all the commits of your branch, `git rebase --signoff main`, then push your branch again with `--force-with-lease`.

Contributions are licensed under the [Apache License 2.0](LICENSE), like the rest of the project (section 5 of the
license).

## Pull requests

- One change per pull request, on a branch created from `main`; bring `main` in with a rebase, not a merge. A pull
  request is squashed into one commit, unless its commits are clean and each makes sense on its own: they are then
  merged as they are.
- A change of behaviour comes with tests, and `mvn verify` passes at the root (see the [README](README.md) to build
  and run). The *Build* check runs it again on each pull request.
- A change of the theme is checked in a browser, and in Mailpit for an email (see *Work on it* in the
  [README of the theme](orgkeep-theme/README.md)). A screenshot in the pull request helps the review.
- A change of behaviour or of a setting updates its page in [`documentation/`](documentation) in the same pull
  request. It is published on https://orgkeep.org/docs/ at the next release, or earlier by a maintainer.
- Follow the style of the surrounding code. Comments are in English.
- A commit message starts with a short summary line, followed by why the change is needed when it is not obvious.
- No IDE files or build output in the commits (`target`, `node_modules`, `dist`, `.quinoa`).

## Where things go

Three Maven modules, built together by the `pom.xml` at the root, with one version:

### `orgkeep-core`: the REST API

The packages are under `org.orgkeep`:

- `api`: the contract shared with other modules (service interfaces, request and response records, events). It
  depends on nothing else in the core.
- `components`: the features, nested like the model (a product lives in its catalog, a member in its organisation),
  each with its REST resource, its service and its mapper.
- `repository/keycloak`: the only package that uses the Keycloak admin client.

Code style of the project: Lombok `@Slf4j` for logging, constructor injection with `@RequiredArgsConstructor` and
`private final` fields, and the CDI scopes kept strict (no request-scoped bean injected into an application-scoped
one).

The tests start their own Keycloak with Quarkus Dev Services and work in throwaway realms: Docker must be running.

### `orgkeep-dashboard`: the dashboard

**The dashboard is only a front.** It embeds the core and always goes through its REST API, with the session of the
user: it never calls Keycloak and holds no business rule. A missing rule or check belongs in the core, not here.

- `src/main/webui`: the front, React and TypeScript with Vite, Mantine and TanStack Query. The code is meant to stay
  simple and readable: explicit rather than clever.
- The front tests use Vitest and Testing Library, next to the code (`login.ts` and `login.test.ts`). From
  `src/main/webui`: `npm test` runs them once and writes the coverage report (`coverage/lcov.info`),
  `npm run test:watch` runs them again at each change. `mvn verify` runs them too, so a failing front test fails the
  build.
- `src/main/java`: only the authentication of the browser (the session and the CSRF protection).

### `orgkeep-theme`: the Keycloak theme

Everything is under `src/main/resources/theme/orgkeep`, one folder per type of theme: `login`, `email`, `account`.

The theme inherits from the default themes of Keycloak and only changes their appearance: CSS rather than copied
templates, nothing specific to Orgkeep in the flows. The less is copied, the less there is to update when Keycloak
changes version. Texts go in the `messages` files, with keys prefixed `orgkeep` so that they never replace a key of
Keycloak.

### `documentation`: the documentation of the site

Markdown pages, with their screenshots in `images/`, English. Each page starts with a front matter (`title`,
`description`, `sidebar.order`) read by the site generator (Astro Starlight, in the repository `orgkeep.github.io`).
Links between pages are relative and end with a `/` (`../reference/configuration/`), so that they keep working when a
version of the documentation gets its own folder. The sidebar is built from the folders and files: a page is placed by
its `sidebar.order` (lower first), a folder becomes a group named after it, placed by the lowest `sidebar.order` of its
pages, so no list of pages is kept in the site. A workflow copies this folder into the site at each release.
