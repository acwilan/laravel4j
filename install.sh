#!/usr/bin/env sh
set -eu

# install.sh — install the laravel4j CLI wrapper.
#
# Downloads bin/laravel4j from the repository and installs it into
# $PREFIX/bin (default $HOME/.local/bin). Override the source with
# LARAVEL4J_REPO and LARAVEL4J_INSTALL_REF (a branch or a v* tag).

repo="${LARAVEL4J_REPO:-acwilan/laravel4j}"
ref="${LARAVEL4J_INSTALL_REF:-main}"
prefix="${PREFIX:-$HOME/.local}"
bin_dir="$prefix/bin"
url="https://raw.githubusercontent.com/$repo/$ref/bin/laravel4j"

command -v curl >/dev/null 2>&1 || {
    printf 'install.sh: curl is required.\n' >&2
    exit 1
}

mkdir -p "$bin_dir"
curl -fsSL "$url" -o "$bin_dir/laravel4j"
chmod +x "$bin_dir/laravel4j"

printf 'Installed laravel4j to %s\n' "$bin_dir/laravel4j"
case ":$PATH:" in
    *":$bin_dir:"*) ;;
    *) printf 'Add %s to your PATH to run "laravel4j".\n' "$bin_dir" ;;
esac