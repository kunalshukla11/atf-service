# AimtoFit phase one on OCI

Run ATF from the `atf-service` project root, following the MJW service workflow. `docker-compose-local-stack.yml` includes local PostgreSQL, Spring Boot, and Next.js. The OCI Compose file runs Spring, Next.js, and ATF's Caddy and connects to PostgreSQL 17 on the existing DB VM. ATF declares its own `atf_network` bridge. ATF and MJW have separate Docker networks and Caddy storage.

## Memory and host checks

The app VM sample reported 11.65 GiB RAM, about 10.6 GiB available, 2 CPUs, and zero swap. MJW Spring was using about 376 MiB and Caddy about 14 MiB. The MJW frontend was stopped during that measurement. The earlier 1 GiB figure was a proposed Spring-container limit. The inspected MJW containers had no configured memory caps. Keep MJW's settings and the VM shape as they are for the initial ATF rollout.

ATF's OCI runtime limits are 1 GiB for Next.js, 768 MiB for Spring and 128 MiB for Caddy. The 1.875 GiB total covers running containers. Build off-host if practical, or build one image at a time on the 2-CPU VM. With both stacks running, check `free -h`, `docker stats --no-stream`, and `df -h` under representative traffic before revisiting limits.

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
3. Set `ATF_BIND_IP` to the ATF secondary private IP assigned to the VM. Arrange for a second OCI public IPv4 address mapped to it. Both ATF DNS A records use the second public address.

## Environment on the existing VM and future provisioning

On the existing app VM, edit the shared environment file and add the ATF entries from the repo template:

```sh
cd ~/atf-service
${EDITOR:-vi} "$HOME/.env"
docker-compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml config --quiet
```

Set `ATF_BIND_IP` to ATF's secondary **private** IPv4 address as shown by `ip -br -4 address`. Compose uses it as the host-side bind address for Caddy's TCP ports 80 and 443. OCI maps the reserved public IP to that address. Keep MJW Caddy bound to the VM's primary private address before starting ATF Caddy. Use the same `--env-file "$HOME/.env"` option on the Compose commands below if those variables are not already exported.

For future VM provisioning, apply [the review patch](../infra/mjw-oci-infra/atf-cloud-init.patch) from the MJW infrastructure checkout. It adds optional `atf_environment` tfvars and appends ATF keys to `/home/ubuntu/.env` on first boot. The fields are `bind_ip`, `db_host`, `postgres_user`, `postgres_password`, and `jwt_secret`. The file is owned by `ubuntu` with mode 0600.

The patch handles environment injection. Provision the secondary IP, public mapping and guest IP configuration separately. Cloud-init first-boot scripts do not backfill the existing VM's shared environment file. Review the Terraform plan for changes to instance metadata or replacement before applying. Terraform state and OCI instance user data can contain the supplied credentials and must be restricted accordingly.

## OCI staging and ingress cutover

From `atf-service`, with the ATF OCI environment loaded:

```sh
docker compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml config --quiet
docker compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml build atf_service
docker compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml build atf_app
docker compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml up -d --wait atf_app atf_service
docker compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml exec -T atf_service \
  curl -fsS http://127.0.0.1:8080/api/test
docker compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml run --rm --no-deps caddy \
  caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile
```

During the approved maintenance window, change MJW Caddy's published ports to bind only its primary private IP. Recreate only MJW Caddy using its existing Compose invocation and `up -d --no-deps caddy`. Verify both MJW hostnames. Start ATF Caddy with `docker compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml up -d caddy`.

```sh
curl -fsS https://aimtofit.com/api/test
curl -fsS https://aimtofit-service.com/api/test
curl -fsS https://aimtofit-service.com/actuator/health
```

The first two commands return `hello`. Browser auth uses the frontend origin at `https://aimtofit.com/api/auth/*` for the first-party cookie. If the ingress cutover fails, stop ATF Caddy, restore the original MJW port bindings, recreate only MJW Caddy, and repeat the MJW HTTPS checks. The OCI owner reviews and applies the IP and ingress changes.
