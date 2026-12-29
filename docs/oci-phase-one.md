# AimtoFit phase one on OCI

Run ATF from the `atf-service` project root, following the MJW service workflow. `docker-compose-local-stack.yml` includes local PostgreSQL, Spring Boot, and Next.js. The OCI Compose file runs Spring and Next.js on the existing app VM and connects to PostgreSQL 17 on the existing DB VM. Shared Caddy runs from the separate `~/shared-ingress-oci` project, joins the shared `oci_ingress` bridge alongside both app stacks, and owns HTTP and HTTPS ingress.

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

## Deployment order

Deploy the separate `shared-ingress-oci` directory alongside the MJW and ATF checkouts on the app VM. Follow its `README.md` for staging, stopping the old app containers, starting MJW then ATF then shared Caddy, and rolling back. On the app VM the guide is at `~/shared-ingress-oci/README.md`.
