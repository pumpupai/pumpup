# Agent sandbox: what the `Bash` tool runs in (one throwaway container per call, run workspace bind-mounted).
# Red Hat stack: CentOS Stream 10 minimal (RHEL 10 upstream, needs x86-64-v3) + EPEL 10; python from uv,
# not the OS. Base + RPMs float (quay.io drops old Stream digests; Stream keeps only the current NVR); uv: release tag.
FROM quay.io/centos/centos:stream10-minimal

COPY --from=ghcr.io/astral-sh/uv:0.12.8 /uv /uvx /usr/local/bin/

# ImageMagick + ripgrep come from EPEL. bash/coreutils-single/curl-minimal are already in the base.
# hadolint ignore=DL3041
RUN microdnf install -y epel-release \
 && microdnf install -y findutils tar gzip unzip which procps-ng tree less file patch bc \
      jq poppler-utils ImageMagick ripgrep \
 && microdnf clean all

# The container runs as the workspace owner's uid, which has no home here: interpreter + venv live in
# world-readable /opt, HOME and uv's cache in /tmp.
ENV UV_PYTHON_INSTALL_DIR=/opt/uv/python UV_CACHE_DIR=/tmp/uv-cache UV_PYTHON_PREFERENCE=only-managed \
    PATH=/opt/venv/bin:$PATH HOME=/tmp TZ=UTC LANG=C.UTF-8
# The venv's packages on every interpreter's path, so `uv run` and its inline-dependency envs see them too.
ENV PYTHONPATH=/opt/venv/lib/python3.14/site-packages
# ImageMagick spills to /tmp past these, instead of hitting the container's 512 MB memory cap (exit 137).
ENV MAGICK_MEMORY_LIMIT=256MiB MAGICK_MAP_LIMIT=512MiB MAGICK_AREA_LIMIT=64MP MAGICK_DISK_LIMIT=1GiB
# Interpreter + venv before the requirements COPY — a pin bump then reuses the cached interpreter layer.
RUN uv python install 3.14.7 \
 && uv venv /opt/venv --python 3.14.7 \
 && rm -rf /tmp/uv-cache
COPY requirements.txt /opt/requirements.txt
RUN uv pip install --python /opt/venv -r /opt/requirements.txt \
 && rm -rf /tmp/uv-cache
# Our report library (pumpup.report); its dependencies are pinned in requirements.txt above. `pumpup` is a
# named build context (pylib/), not a stage.
# hadolint ignore=DL3022
COPY --from=pumpup . /opt/pumpup
RUN uv pip install --python /opt/venv --no-deps /opt/pumpup \
 && rm -rf /tmp/uv-cache

# [tmp slack] Slack CLI (a Bun single binary): the stopgap until the Slack app is in the Marketplace (#250).
# TARGETARCH: amd64 for the pushed image, arm64 for a local build on a Mac.
ARG TARGETARCH
# no update notice, and no diagnostic log file in the run's /tmp
ENV SLACKCLI_NO_UPDATE_NOTIFIER=1 SLACKCLI_LOG_LEVEL=off
RUN suffix=$([ "$TARGETARCH" = arm64 ] && echo -arm64 || true) \
 && curl -fsSL -o /usr/local/bin/slackcli \
      "https://github.com/shaharia-lab/slackcli/releases/download/v0.19.0/slackcli-linux$suffix" \
 && chmod 755 /usr/local/bin/slackcli

WORKDIR /
