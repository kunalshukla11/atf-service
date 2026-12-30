# AimtoFit phase one on OCI

Run ATF from the `atf-service` project root, following the MJW service workflow. `docker-compose-local-stack.yml` includes local PostgreSQL, Spring Boot, and Next.js. The OCI Compose file runs Spring and Next.js on the existing app VM and connects to PostgreSQL 17 on the existing DB VM. Shared Caddy runs from the separate `~/shared-ingress-oci` project, joins the shared `oci_ingress` bridge alongside both app stacks, and owns HTTP and HTTPS ingress.

## Memory and host checks

The app VM sample reported 11.65 GiB RAM, about 10.6 GiB available, 2 CPUs, and zero swap. MJW Spring was using about 376 MiB and Caddy about 14 MiB. The MJW frontend was stopped during that measurement. The earlier 1 GiB figure was a proposed Spring-container limit. The inspected MJW containers had no configured memory caps. Keep MJW's settings and the VM shape as they are for the initial ATF rollout.

ATF's OCI runtime limits are 1 GiB for Next.js and 768 MiB for Spring. Shared Caddy takes the place of MJW's existing Caddy. Build off-host if practical, or build one image at a time on the 2-CPU VM. With both stacks running, check `free -h`, `docker stats --no-stream`, and `df -h` under representative traffic before revisiting limits.

## PostgreSQL and environment

MJW's JDBC configuration uses `postgres` on port 5432. Checked-in Terraform gives the DB VM the private address `10.0.0.110`. Verify the live host and backup coverage. Review DB ingress and privileges inherited from PUBLIC before provisioning ATF access.

ATF uses the same database login as MJW. On startup it creates `atf_service` if absent, before Liquibase applies migrations. The connecting role owns the new schema.

   For an existing installation that has already applied ATF changeset 001 in the old `atf` schema, stop ATF before upgrading. If `atf_service` is absent, rename the existing schema and let Liquibase refresh the checksum for the schema-name edit. This preserves account data and migration history. Run as the schema and table owner:

   ```sql
   BEGIN;
   ALTER SCHEMA atf RENAME TO atf_service;
   UPDATE atf_service.databasechangelog SET md5sum = NULL WHERE id = '001' AND author = 'atf';
   COMMIT;
   ```

OCI Compose reads `ATF_DB_HOST`, `ATF_POSTGRES_USER`, and `ATF_POSTGRES_PASSWORD` entries from the shared environment. Generate the ATF JWT signing key with `openssl rand -base64 32`.

## Environment on the existing VM and future provisioning

On the existing app VM, edit the shared environment file and add the ATF entries from the repo template:

```sh
cd ~/atf-service
${EDITOR:-vi} "$HOME/.env"
docker-compose --env-file "$HOME/.env" -f docker-compose-oci-apps.yml config --quiet
```


For future app VMs, set `atf_environment` in the `mjw-oci-infra` Terraform inputs with `db_host`, `postgres_user`, `postgres_password`, and `jwt_secret`. Cloud-init writes those values to the shared environment file on first boot with owner `ubuntu` and mode 0600.

Both ATF hostnames use the existing public IP for MJW. Cloud-init first-boot scripts do not backfill the existing VM's shared environment file. Review the Terraform plan for changes to instance metadata or replacement before applying. Terraform state and OCI instance user data can contain the supplied credentials and must be restricted accordingly.

## Checkpoints

ATF repositories each have a local `checkpoint/pre-shared-caddy` tag. The pre-change MJW source references observed locally were `mjw-app bdf1f38`, `mjw-service 1bf0ad6`, and `mjw-oci-infra 08d05ee`. Record the live OCI checkout revisions separately, since they may differ.

## Deployment order

Deploy the separate `shared-ingress-oci` directory alongside the MJW and ATF checkouts on the app VM. Follow its `README.md` for staging, stopping the old app containers, starting MJW then ATF then shared Caddy, and rolling back. On the app VM the guide is at `~/shared-ingress-oci/README.md`.
