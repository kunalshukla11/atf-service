# AimtoFit phase one on OCI

Run ATF from the `atf-service` project root, following the MJW service workflow. `docker-compose-local-stack.yml` includes local PostgreSQL, Spring Boot, and Next.js. The OCI Compose file runs Spring and Next.js on the existing app VM and connects to PostgreSQL 17 on the existing DB VM. Shared Caddy runs from the infrastructure checkout, joins both app networks, and owns HTTP and HTTPS ingress.

## Memory and host checks

The app VM sample reported 11.65 GiB RAM, about 10.6 GiB available, 2 CPUs, and zero swap. MJW Spring was using about 376 MiB and Caddy about 14 MiB. The MJW frontend was stopped during that measurement. The earlier 1 GiB figure was a proposed Spring-container limit. The inspected MJW containers had no configured memory caps. Keep MJW's settings and the VM shape as they are for the initial ATF rollout.

ATF's OCI runtime limits are 1 GiB for Next.js and 768 MiB for Spring. Shared Caddy takes the place of MJW's existing Caddy. Build off-host if practical, or build one image at a time on the 2-CPU VM. With both stacks running, check `free -h`, `docker stats --no-stream`, and `df -h` under representative traffic before revisiting limits.

## PostgreSQL and environment

MJW's JDBC configuration uses `postgres` on port 5432. Checked-in Terraform gives the DB VM the private address `10.0.0.110`. Verify the live host and backup coverage. Review DB ingress and privileges inherited from PUBLIC before provisioning ATF access.

1. Connect to the existing database as its administrator with `psql -X -v ON_ERROR_STOP=1 --dbname postgres`. Run this one-time setup and enter the ATF role password when prompted. Spring and Liquibase use that role, matching MJW’s credential flow.

   ```sql
   BEGIN;
   CREATE ROLE atf_runtime LOGIN;
   GRANT CONNECT ON DATABASE postgres TO atf_runtime;
   CREATE SCHEMA atf AUTHORIZATION atf_runtime;
   REVOKE ALL ON SCHEMA atf FROM PUBLIC;
   COMMIT;
   \password atf_runtime
   ```

2. Add the ATF keys from `.env.oci.example` to the existing Terraform-generated `/home/ubuntu/.env`. Leave the MJW values in place. OCI Compose maps `ATF_POSTGRES_USER` and `ATF_POSTGRES_PASSWORD` to Spring's standard PostgreSQL environment variables. Generate the ATF JWT signing key with `openssl rand -base64 32`.

## Environment on the existing VM and future provisioning

On the existing app VM, edit the shared environment file and add the ATF entries from the repo template:

```sh
cd ~/atf-service
${EDITOR:-vi} "$HOME/.env"
docker-compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml config --quiet
```


For future VM provisioning, apply [the review patch](../infra/mjw-oci-infra/atf-cloud-init.patch) from the MJW infrastructure checkout. It adds optional `atf_environment` tfvars and appends ATF keys to `/home/ubuntu/.env` on first boot. The fields are `db_host`, `postgres_user`, `postgres_password`, and `jwt_secret`. The file is owned by `ubuntu` with mode 0600.

The patch handles environment injection. Both ATF hostnames use the existing public IP for MJW. Cloud-init first-boot scripts do not backfill the existing VM's shared environment file. Review the Terraform plan for changes to instance metadata or replacement before applying. Terraform state and OCI instance user data can contain the supplied credentials and must be restricted accordingly.

## Checkpoints

ATF repositories each have a local `checkpoint/pre-shared-caddy` tag. The pre-change MJW source references observed locally were `mjw-app bdf1f38`, `mjw-service 1bf0ad6`, and `mjw-oci-infra 08d05ee`. Record the live OCI checkout revisions separately, since they may differ.

## Stage ATF

From `atf-service` on the app VM, with the ATF keys in `$HOME/.env`:

```sh
docker network inspect atf_atf_network >/dev/null 2>&1 || docker network create atf_atf_network
docker compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml config --quiet
docker compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml build atf_service
docker compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml build atf_app
docker compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml up -d --wait
docker exec atf_service_container curl -fsS http://127.0.0.1:8080/api/test
```

Keep the existing ATF bridge if present. Confirm the two ATF containers are healthy and the smoke test returns `hello` before changing live ingress.

## Stage shared ingress

Copy the [shared Caddy directory](../infra/mjw-oci-infra/shared-ingress) into the `mjw-oci-infra` checkout on the app VM. Check that its Caddyfile includes all routes from the live MJW Caddyfile. Save the original configuration and back up the TLS volumes. Identify the live Docker bridge, volume names, and image:

```sh
docker inspect mjw_caddy_container --format '{{range $name, $_ := .NetworkSettings.Networks}}{{println $name}}{{end}}'
docker inspect mjw_caddy_container --format '{{range .Mounts}}{{println .Destination .Name}}{{end}}'
docker inspect mjw_caddy_container --format '{{.Image}}'
docker ps --format 'table {{.Names}}\t{{.Ports}}'
```

From the shared-ingress directory, export `MJW_DOCKER_NETWORK`, `MJW_CADDY_DATA` (the `/data` volume), `MJW_CADDY_CONFIG` (the `/config` volume) and optionally `CADDY_IMAGE` to reuse an existing image reference. Validate without mounting live TLS storage or binding ports:

```sh
docker compose config --quiet
docker run --rm --entrypoint caddy -v "$PWD/Caddyfile:/etc/caddy/Caddyfile:ro"   "${CADDY_IMAGE:-caddy:2}" validate --config /etc/caddy/Caddyfile --adapter caddyfile
```

Point both ATF DNS A records at the app VM's existing public IP. Check MJW HTTPS before the handoff.

## Cutover and rollback

During the maintenance window, from the shared-ingress directory:

```sh
docker stop mjw_caddy_container
docker compose up -d
```

If a legacy `atf_caddy_container` is running, stop it before starting shared Caddy as well. Keep all frontend, backend, and database containers running. Keep the stopped legacy MJW Caddy for rollback. The handoff can briefly interrupt MJW HTTPS.

```sh
curl -fsS https://oci.dev.app.myjourneywings.com/ -o /dev/null
curl -fsS https://oci.dev.service.myjourneywings.com/actuator/health
curl -fsS https://aimtofit.com/api/test
curl -fsS https://aimtofit-service.com/api/test
```

Both ATF API checks should return `hello`. Browser auth uses `https://aimtofit.com/api/auth/*`.

If either MJW route fails after the switch, free ports 80 and 443 and restart the original MJW Caddy:

```sh
docker compose stop caddy
docker start mjw_caddy_container
```

After verifying the shared ingress, apply the [MJW Compose patch](../infra/mjw-service-shared-ingress.patch) from the MJW service checkout using `git apply`. It removes MJW's former Caddy service and adopts its existing bridge as an external network. Set `MJW_DOCKER_NETWORK` for future MJW Compose invocations. Keep the stopped old container and its original config until the rollback window closes. The new Caddy reuses those TLS volumes. Avoid removing either volume during cleanup.
