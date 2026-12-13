class Laravel4j < Formula
  desc "Generate Laravel4j applications from a verified launcher"
  homepage "https://github.com/acwilan/laravel4j"
  # Bump the tag and sha256 for each tagged release.
  url "https://github.com/acwilan/laravel4j/raw/v0.1.0/bin/laravel4j"
  sha256 "c687c5b5fa87f73eb36b54c4828715b09c57229556c01c0bb0a61bc4e816f6c5"
  license "Apache-2.0"

  depends_on "openjdk@25"

  def install
    bin.install "laravel4j"
  end

  test do
    system "sh", "-n", "#{bin}/laravel4j"
  end
end