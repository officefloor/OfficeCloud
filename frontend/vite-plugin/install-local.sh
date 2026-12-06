#!/usr/bin/env bash
#
# Tests the plugin, then publishes it to the local registry on this computer, as
# mvn install puts a component in the local Maven repository. Until it is
# published to npm, this is how the template and OfficeAssistant get it.
#
#   ./install-local.sh
#   ./install-local.sh --skip-tests   Publish without testing, as build-local.sh does
#
# The registry is Verdaccio, in the container officeassistant-registry, at
# http://127.0.0.1:4873, and on the Docker network officeassistant, where
# OfficeAssistant's container reaches it by name. OfficeBootstrap's local
# configuration starts it with OfficeAssistant. When it is not running, this
# starts it. Its packages are kept in the volume officeassistant-registry, so
# starting it again keeps them.
#
# The same version is published again each time, as a Maven SNAPSHOT is. Its
# integrity then changes, so this updates the lock files of OfficeTemplate,
# beside this repository, and of the applications in ~/.officefloor/dev. Any
# other front end already using it takes the new one with:
#   pnpm update @officefloor/officecloud-vite
#
# pnpm finds it through ~/.config/pnpm/config.yaml, which this prints when it
# does not yet name the registry.
#
# Uses Docker, or Podman when Docker is not installed. Set CONTAINER_ENGINE to choose.

set -euo pipefail
cd "$(dirname "$0")"

REGISTRY="http://127.0.0.1:4873/"
CONTAINER="officeassistant-registry"
NETWORK="officeassistant"
# Must match the registry in OfficeBootstrap's local/configuration.json
IMAGE="verdaccio/verdaccio:6.11.4"

# The registry's own user, only for publishing to it on this computer
USER_NAME="officefloor"
USER_PASSWORD="officefloor"

# Choose the container engine
ENGINE="${CONTAINER_ENGINE:-}"
if [[ -z "$ENGINE" ]]; then
	if command -v docker > /dev/null; then
		ENGINE=docker
	elif command -v podman > /dev/null; then
		ENGINE=podman
	else
		echo "Neither Docker nor Podman is installed." >&2
		exit 1
	fi
fi

PACKAGE="$(node -p 'require("./package.json").name')"
VERSION="$(node -p 'require("./package.json").version')"

# Test first, as Maven does before installing
pnpm install --frozen-lockfile
if [[ "${1:-}" != "--skip-tests" ]]; then
	pnpm test
fi

# Start the registry when it is not running, on OfficeAssistant's network
"$ENGINE" network inspect "$NETWORK" > /dev/null 2>&1 || "$ENGINE" network create "$NETWORK" > /dev/null
if ! curl --silent --fail --output /dev/null "${REGISTRY}-/ping"; then
	echo "Starting the local registry"
	"$ENGINE" container rm --force "$CONTAINER" > /dev/null 2>&1 || true
	"$ENGINE" run --detach --name "$CONTAINER" --restart unless-stopped \
		--network "$NETWORK" \
		--publish 127.0.0.1:4873:4873 \
		--volume officeassistant-registry:/verdaccio/storage \
		"$IMAGE" > /dev/null
	for _ in $(seq 60); do
		curl --silent --fail --output /dev/null "${REGISTRY}-/ping" && break
		sleep 1
	done
	curl --silent --fail --output /dev/null "${REGISTRY}-/ping" || {
		echo "The local registry did not start. See: $ENGINE logs $CONTAINER" >&2
		exit 1
	}
elif ! "$ENGINE" container inspect --format '{{json .NetworkSettings.Networks}}' "$CONTAINER" 2>/dev/null \
		| grep --quiet "\"$NETWORK\""; then
	# Started before it joined the network
	"$ENGINE" network connect "$NETWORK" "$CONTAINER"
fi

# Settings only for publishing, so the person's own ~/.npmrc is left alone
SETTINGS="$(mktemp)"
trap 'rm -f "$SETTINGS"' EXIT
AUTH="$(printf '%s:%s' "$USER_NAME" "$USER_PASSWORD" | base64)"
printf '@officefloor:registry=%s\n//127.0.0.1:4873/:_auth=%s\n' "$REGISTRY" "$AUTH" > "$SETTINGS"
export NPM_CONFIG_USERCONFIG="$SETTINGS"

# Create the registry's user the first time. Afterwards it is already there.
curl --silent --output /dev/null --request PUT --header 'Content-Type: application/json' \
	--data "{\"name\":\"$USER_NAME\",\"password\":\"$USER_PASSWORD\"}" \
	"${REGISTRY}-/user/org.couchdb.user:$USER_NAME"

# Replace the version already there, as a registry never takes a version twice
if pnpm view "$PACKAGE@$VERSION" version > /dev/null 2>&1; then
	pnpm unpublish "$PACKAGE@$VERSION" --force > /dev/null
fi
pnpm publish --no-git-checks

echo
echo "Installed $PACKAGE@$VERSION in the local registry, $REGISTRY"

# A lock file keeps the integrity of the version published before, which pnpm
# then refuses. So the template and OfficeAssistant's applications on this
# computer take the new one. Only the lock file changes: each installs from it
# when next built, where it is built.
TEMPLATE="$(cd ../../.. && pwd)/OfficeTemplate"
DEV="$HOME/.officefloor/dev"
for FOLDER in "$TEMPLATE" "$DEV"; do
	[[ -d "$FOLDER" ]] || continue
	find "$FOLDER" -maxdepth 4 -name node_modules -prune -o -name pnpm-lock.yaml -print \
		| while read -r LOCK; do
			grep --quiet --fixed-strings "'$PACKAGE@$VERSION'" "$LOCK" || continue
			echo "Updating $(dirname "$LOCK")"
			# Named here, so this works before the person's pnpm settings name the registry
			(cd "$(dirname "$LOCK")" && pnpm update "$PACKAGE" --lockfile-only \
				"--config.@officefloor:registry=$REGISTRY" \
				'--config.minimum-release-age-exclude=@officefloor/*' > /dev/null)
		done
done

# pnpm refuses a package published in the last day, so a fresh one is let through
PNPM_SETTINGS="${XDG_CONFIG_HOME:-$HOME/.config}/pnpm/config.yaml"
if ! grep --quiet --fixed-strings "@officefloor" "$PNPM_SETTINGS" 2>/dev/null; then
	echo "So pnpm on this computer finds it, add these lines to $PNPM_SETTINGS:"
	echo "  registries:"
	echo "    \"@officefloor\": $REGISTRY"
	echo "  minimumReleaseAgeExclude:"
	echo "    - \"@officefloor/*\""
fi
echo "Any other front end already using it takes this one with: pnpm update $PACKAGE"
