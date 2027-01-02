{
  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixpkgs-unstable";

  outputs =
    { nixpkgs, ... }:
    let
      forAllSystems = nixpkgs.lib.genAttrs [
        "x86_64-linux"
        "aarch64-darwin"
      ];
    in
    {
      devShells = forAllSystems (
        system:
        let
          pkgs = import nixpkgs {
            inherit system;
            config = {
              allowUnfree = true;
              android_sdk.accept_license = true;
            };
          };
          buildTools = "36.0.0";
          android = pkgs.androidenv.composeAndroidPackages {
            platformVersions = [ "36" ];
            buildToolsVersions = [ buildTools ];
            cmakeVersions = [ "3.31.6" ];
            includeNDK = true;
            ndkVersions = [ "29.0.14206865" ];
          };
          sdk = "${android.androidsdk}/libexec/android-sdk";
        in
        {
          default = pkgs.mkShell (
            {
              packages = with pkgs; [
                nodejs
                pnpm
                git
                stgit
                jdk21
                # src/native and the wallet engine each pin their own toolchain
                rustup
                cargo-ndk
              ];

              JAVA_HOME = pkgs.jdk21.home;
              ANDROID_HOME = sdk;
              ANDROID_SDK_ROOT = sdk;
              LIBCLANG_PATH = "${pkgs.llvmPackages.libclang.lib}/lib";
              # gradle prefers a profile-installed cargo over PATH otherwise
              CARGO = "${pkgs.rustup}/bin/cargo";
            }
            // pkgs.lib.optionalAttrs pkgs.stdenv.hostPlatform.isLinux {
              # host build scripts get the NDK clang as CC, which finds no libc headers on NixOS
              HOST_CC = "${pkgs.stdenv.cc}/bin/cc";
              # the aapt2 AGP pulls from maven is a generic ELF, unusable on NixOS
              GRADLE_OPTS = "-Dorg.gradle.project.android.aapt2FromMavenOverride=${sdk}/build-tools/${buildTools}/aapt2";
            }
          );
        }
      );
    };
}
