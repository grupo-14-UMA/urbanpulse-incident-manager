#!/bin/sh
set -eu

sed "s/__MANAGEMENT_SERVER_PORT__/${MANAGEMENT_SERVER_PORT}/g" \
	/etc/prometheus/prometheus.yml.template > /prometheus/generated-config.yml

exec /bin/prometheus --config.file=/prometheus/generated-config.yml "$@"
