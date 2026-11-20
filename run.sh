#!/usr/bin/env bash

usage() {
	printf 'Usage: %s <group> <command> [<args>]\n' "$0"
	printf '  group:   app, db, proxy-cz, proxy-sk\n'
	printf '  command: start, stop\n'
}

RUN_GROUP="$1"
RUN_COMMAND="$2"

case "$RUN_COMMAND" in
	start)
		RUN_ARGS=(up)
		;;
	stop)
		RUN_ARGS=(down)
		;;
	*)
		printf 'Invalid command: %s\n' "$RUN_COMMAND"
		usage
		exit 1
		;;
esac

shift 2

source .envrc

case "$RUN_GROUP" in
	app|db)
		# Same project for both (its name prefixes their volumes), so the other
		# one isn't an orphan.
		export COMPOSE_IGNORE_ORPHANS=1
		COMPOSE_ARGS=(--project-directory . -f "docker/$RUN_GROUP/docker-compose.yml")
		;;
	proxy-cz|proxy-sk)
		country="${RUN_GROUP#proxy-}"
		env_var="PROXY_${country^^}_ENV_FILE"
		if [ -z "${!env_var:-}" ]; then
			printf '%s is not set\n' "$env_var"
			exit 1
		fi
		COMPOSE_ARGS=(-f docker/proxy/compose.yml -p "$RUN_GROUP" --env-file "${!env_var}")
		;;
	*)
		printf 'Invalid group: %s\n' "$RUN_GROUP"
		usage
		exit 1
		;;
esac

printf 'Group: %s\n' "$RUN_GROUP"
printf 'Args:  %s\n' "${RUN_ARGS[*]}"

exec docker compose "${COMPOSE_ARGS[@]}" "${RUN_ARGS[@]}" "$@"
