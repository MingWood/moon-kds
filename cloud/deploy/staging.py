"""Moon Cloud on the Moonbase staging box (moonbase-dev-env), next to Moonbase.

    python3 cloud/deploy/staging.py status
    python3 cloud/deploy/staging.py db-setup          # role + database "kds" on the box's Postgres (idempotent)
    python3 cloud/deploy/staging.py deploy [TAG]      # pull ghcr.io/mingwood/moon-kds-cloud:TAG (default sha-<HEAD>), (re)start it
    python3 cloud/deploy/staging.py expose            # CloudFront /kds/* -> box:8090, and the SG rule for it
    python3 cloud/deploy/staging.py smoke             # end-to-end check through the public URL
    python3 cloud/deploy/staging.py run 'docker logs --tail 50 moon-kds-cloud'

Needs boto3 and AWS credentials for the dev environment. It only ever touches resources tagged
Project=moonbase-dev-env and ManagedBy=claude, and refuses the ones Moonbase's CLAUDE.md protects.

On the box:
  - its own database "kds" (owner role "kds") in the box's Postgres 17. Moonbase's database is
    not touched. The role's password and the internal API token are generated on the box, in
    /opt/moon-kds/kds.env (root only), and never copied off.
  - the server as a Docker container "moon-kds-cloud", host networking (Postgres listens on
    localhost only): public API on :8090 (reachable only from CloudFront), internal API on
    127.0.0.1:8091. Capped at 384 MB / 0.75 CPU so it can't starve Moonbase on the t3.small.
"""

import os
import subprocess
import sys
import time
from pathlib import Path

import boto3

REGION = "us-west-1"
PROJECT = "moonbase-dev-env"
INSTANCE = "i-09ff805df563aeebb"
# Moonbase's CLAUDE.md: never touch these.
FORBIDDEN = {"i-0a0232230a0d37411", "i-0228cde5e0ed0a9ab", "sg-0410e11e23e6dc196", "sg-0de4c16c6eb5e676b", "sg-0a2a5546a2b476466"}
IMAGE = "ghcr.io/mingwood/moon-kds-cloud"
PUBLIC_PORT = 8090
INTERNAL_PORT = 8091
SECURITY_GROUP = "moon-kds-staging"
CLOUDFRONT_PREFIX_LIST = "com.amazonaws.global.cloudfront.origin-facing"
DEV_SHOP_SEED = "moonwake-dev-shop-1"  # debug tablets' test CA (TabletIdentity.DEV_SHOP_SEED); staging only
ROOT = Path(__file__).resolve().parents[2]

ec2 = boto3.client("ec2", region_name=REGION)
ssm = boto3.client("ssm", region_name=REGION)
cloudfront = boto3.client("cloudfront")


def log(msg: str) -> None:
    print(f"[kds-staging] {msg}", file=sys.stderr)


def require_ours(tags, what: str) -> None:
    if what in FORBIDDEN:
        raise SystemExit(f"refusing to touch {what}: protected by Moonbase's CLAUDE.md")
    tags = tags or []
    if {"Key": "Project", "Value": PROJECT} not in tags or {"Key": "ManagedBy", "Value": "claude"} not in tags:
        raise SystemExit(f"refusing to touch {what}: not tagged Project={PROJECT}, ManagedBy=claude")


def instance() -> dict:
    inst = ec2.describe_instances(InstanceIds=[INSTANCE])["Reservations"][0]["Instances"][0]
    require_ours(inst.get("Tags"), inst["InstanceId"])
    return inst


def run(script: str, timeout: int = 900) -> str:
    inst = instance()
    cmd = ssm.send_command(
        InstanceIds=[inst["InstanceId"]],
        DocumentName="AWS-RunShellScript",
        Parameters={"commands": [script], "executionTimeout": [str(timeout)]},
        Comment="moon-kds staging",
    )["Command"]["CommandId"]
    while True:
        time.sleep(2)
        try:
            r = ssm.get_command_invocation(CommandId=cmd, InstanceId=inst["InstanceId"])
        except ssm.exceptions.InvocationDoesNotExist:
            continue
        if r["Status"] in ("Pending", "InProgress", "Delayed"):
            continue
        out = r["StandardOutputContent"] + r["StandardErrorContent"]
        if r["Status"] != "Success":
            raise SystemExit(f"command {r['Status']}:\n{out}")
        return out


def distribution() -> dict:
    for d in cloudfront.list_distributions()["DistributionList"].get("Items", []):
        if d["Comment"] != PROJECT:
            continue
        tags = cloudfront.list_tags_for_resource(Resource=d["ARN"])["Tags"]["Items"]
        require_ours(tags, d["Id"])
        return d
    raise SystemExit("no moonbase-dev-env CloudFront distribution")


def base_url() -> str:
    return f"https://{distribution()['DomainName']}"


# --------------------------------------------------------------------------------- commands

DB_SETUP = r"""
set -euo pipefail
install -d -m 700 -o root -g root /opt/moon-kds
PSQL="sudo -u postgres psql -v ON_ERROR_STOP=1 -qAt"
if [ ! -s /opt/moon-kds/kds.env ]; then
  PW=$(openssl rand -hex 24)
  TOKEN=$(openssl rand -hex 32)
  $PSQL -c "DO \$\$ BEGIN IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'kds') THEN CREATE ROLE kds LOGIN; END IF; END \$\$;"
  # Password via stdin, so it never appears in a process list or the SSM output.
  printf "ALTER ROLE kds PASSWORD '%s';\n" "$PW" | $PSQL
  umask 077
  cat > /opt/moon-kds/kds.env <<EOF
KDS_DB_URL=jdbc:postgresql://127.0.0.1:5432/kds
KDS_DB_USER=kds
KDS_DB_PASSWORD=$PW
KDS_INTERNAL_TOKEN=$TOKEN
KDS_DEV_SHOP_SEED=__SEED__
KDS_SHOP_ZONE=America/Los_Angeles
EOF
  echo "created role kds and /opt/moon-kds/kds.env"
fi
if [ -z "$($PSQL -c "SELECT 1 FROM pg_database WHERE datname = 'kds'")" ]; then
  sudo -u postgres createdb --owner=kds kds
  echo "created database kds"
fi
# Only the kds role may connect to it.
$PSQL -c "REVOKE ALL ON DATABASE kds FROM PUBLIC; GRANT CONNECT, CREATE, TEMP ON DATABASE kds TO kds;"
echo "databases: $($PSQL -c "SELECT string_agg(datname, ', ' ORDER BY datname) FROM pg_database WHERE NOT datistemplate")"
grep -E '^\s*host' "$($PSQL -c 'SHOW hba_file')" | sed 's/^/pg_hba: /'
""".replace("__SEED__", DEV_SHOP_SEED)


def deploy_script(tag: str) -> str:
    return rf"""
set -euo pipefail
test -s /opt/moon-kds/kds.env || {{ echo "run db-setup first"; exit 1; }}
if ! command -v docker >/dev/null; then dnf install -y -q docker; fi
systemctl enable --now docker >/dev/null 2>&1
docker pull -q {IMAGE}:{tag}
docker rm -f moon-kds-cloud >/dev/null 2>&1 || true
docker run -d --name moon-kds-cloud --restart unless-stopped --network host \
  --env-file /opt/moon-kds/kds.env \
  -e KDS_PORT={PUBLIC_PORT} -e KDS_INTERNAL_PORT={INTERNAL_PORT} -e KDS_INTERNAL_HOST=127.0.0.1 \
  --memory 384m --memory-swap 384m --cpus 0.75 --pids-limit 200 \
  --read-only --tmpfs /tmp:size=32m --security-opt no-new-privileges:true --cap-drop ALL \
  --log-opt max-size=10m --log-opt max-file=5 \
  {IMAGE}:{tag} >/dev/null
for i in $(seq 1 60); do
  if curl -fsS http://127.0.0.1:{PUBLIC_PORT}/kds/health 2>/dev/null; then echo; break; fi
  sleep 2
done
docker ps --filter name=moon-kds-cloud --format '{{{{.Image}}}} {{{{.Status}}}}'
docker stats --no-stream --format 'memory {{{{.MemUsage}}}}' moon-kds-cloud
docker image prune -f >/dev/null
"""


def open_port(inst: dict) -> None:
    """Port 8090 from CloudFront only, in Moon KDS's own security group. CloudFront's prefix list
    counts as many rules, so a second one doesn't fit in Moonbase's group (60-rule quota)."""
    found = ec2.describe_security_groups(Filters=[
        {"Name": "group-name", "Values": [SECURITY_GROUP]}, {"Name": "vpc-id", "Values": [inst["VpcId"]]},
    ])["SecurityGroups"]
    if found:
        sg = found[0]
        sg_id = sg["GroupId"]
        require_ours(sg.get("Tags"), sg_id)
    else:
        sg_id = ec2.create_security_group(
            GroupName=SECURITY_GROUP, VpcId=inst["VpcId"], Description="Moon KDS staging: 8090 from CloudFront only",
            TagSpecifications=[{"ResourceType": "security-group", "Tags": [
                {"Key": "Name", "Value": SECURITY_GROUP},
                {"Key": "Project", "Value": PROJECT},
                {"Key": "ManagedBy", "Value": "claude"},
            ]}],
        )["GroupId"]
        sg = {"IpPermissions": []}
        log(f"created security group {sg_id}")
    if not any(p.get("FromPort") == PUBLIC_PORT for p in sg["IpPermissions"]):
        pl = ec2.describe_managed_prefix_lists(Filters=[{"Name": "prefix-list-name", "Values": [CLOUDFRONT_PREFIX_LIST]}])["PrefixLists"][0]["PrefixListId"]
        ec2.authorize_security_group_ingress(GroupId=sg_id, IpPermissions=[{
            "IpProtocol": "tcp", "FromPort": PUBLIC_PORT, "ToPort": PUBLIC_PORT,
            "PrefixListIds": [{"PrefixListId": pl, "Description": "CloudFront to Moon KDS"}],
        }])
        log(f"opened {PUBLIC_PORT} to CloudFront on {sg_id}")
    current = [g["GroupId"] for g in inst["SecurityGroups"]]
    if sg_id not in current:
        ec2.modify_instance_attribute(InstanceId=inst["InstanceId"], Groups=[*current, sg_id])
        log(f"attached {sg_id} to {inst['InstanceId']} (kept {', '.join(current)})")


def expose() -> None:
    """CloudFront /kds/* -> box:8090 (WebSockets pass through), and port 8090 open to CloudFront only."""
    inst = instance()
    open_port(inst)

    d = distribution()
    got = cloudfront.get_distribution_config(Id=d["Id"])
    cfg, etag = got["DistributionConfig"], got["ETag"]
    origins = cfg["Origins"]["Items"]
    if not any(o["Id"] == "moon-kds" for o in origins):
        base = next(o for o in origins if o["Id"] == "ec2")
        origins.append({
            "Id": "moon-kds", "DomainName": base["DomainName"], "OriginPath": "",
            "CustomHeaders": {"Quantity": 0},
            "CustomOriginConfig": {
                "HTTPPort": PUBLIC_PORT, "HTTPSPort": 443, "OriginProtocolPolicy": "http-only",
                "OriginSslProtocols": {"Quantity": 1, "Items": ["TLSv1.2"]},
                "OriginReadTimeout": 60, "OriginKeepaliveTimeout": 60,
            },
            "ConnectionAttempts": 3, "ConnectionTimeout": 10,
            "OriginShield": {"Enabled": False},
        })
        cfg["Origins"]["Quantity"] = len(origins)
    behaviors = cfg.setdefault("CacheBehaviors", {"Quantity": 0})
    items = behaviors.setdefault("Items", [])
    if not any(b["PathPattern"] == "/kds/*" for b in items):
        default = cfg["DefaultCacheBehavior"]
        items.append({
            "PathPattern": "/kds/*",
            "TargetOriginId": "moon-kds",
            "ViewerProtocolPolicy": "https-only",
            "AllowedMethods": default["AllowedMethods"],
            "Compress": False,
            "SmoothStreaming": False,
            "FieldLevelEncryptionId": "",
            "TrustedSigners": {"Enabled": False, "Quantity": 0},
            "TrustedKeyGroups": {"Enabled": False, "Quantity": 0},
            "LambdaFunctionAssociations": {"Quantity": 0},
            "FunctionAssociations": {"Quantity": 0},
            "CachePolicyId": default["CachePolicyId"],                  # Managed-CachingDisabled
            "OriginRequestPolicyId": default["OriginRequestPolicyId"],  # all viewer headers, so the WebSocket upgrade passes
        })
        behaviors["Quantity"] = len(items)
    cloudfront.update_distribution(Id=d["Id"], IfMatch=etag, DistributionConfig=cfg)
    log(f"distribution {d['Id']} updated; waiting for it to deploy (a few minutes)")
    cloudfront.get_waiter("distribution_deployed").wait(Id=d["Id"], WaiterConfig={"Delay": 20, "MaxAttempts": 60})
    print(f"relay: wss://{d['DomainName']}/kds/relay")


def status() -> None:
    inst = instance()
    print(f"instance: {inst['InstanceId']} {inst['State']['Name']} {inst['InstanceType']}")
    print(f"url:      {base_url()}/kds/health")
    print(run(f"""
free -m | sed -n '1,2p'; df -h / | tail -1
docker ps --filter name=moon-kds-cloud --format '{{{{.Image}}}} {{{{.Status}}}}' 2>/dev/null || echo 'docker not installed'
curl -fsS http://127.0.0.1:{PUBLIC_PORT}/kds/health 2>/dev/null || echo 'moon-kds-cloud not answering'
"""))


def smoke() -> None:
    sys.exit(subprocess.call([str(ROOT / "gradlew"), "-q", ":cloud:server:smoke", f"-Pbase={base_url()}"], cwd=ROOT))


if __name__ == "__main__":
    args = sys.argv[1:]
    match args[:1]:
        case ["status"]: status()
        case ["db-setup"]: print(run(DB_SETUP))
        case ["deploy"]:
            # Default: the image CI built for the commit checked out here (push first).
            sha = subprocess.check_output(["git", "rev-parse", "--short=7", "HEAD"], cwd=ROOT, text=True).strip()
            print(run(deploy_script(args[1] if len(args) > 1 else f"sha-{sha}"), timeout=1200))
        case ["expose"]: expose()
        case ["smoke"]: smoke()
        case ["run"]: print(run(" ".join(args[1:])))
        case _: raise SystemExit(__doc__)
