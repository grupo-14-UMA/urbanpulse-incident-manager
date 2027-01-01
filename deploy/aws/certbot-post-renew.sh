#!/usr/bin/env sh
set -eu
cd /home/ubuntu/urbanpulse
docker compose -f docker-compose.yml -f deploy/aws/compose.aws.yaml start panel
