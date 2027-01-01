"""THE LOGIN SERVER THE RESTRICTED KERBEROS TEST RUNS ON (docs/designs/2026-12-24-server-auth-delegation.md, "The
restricted kind"): MIT's, unmodified, its accounts in OpenLDAP, which is where it keeps for whom an account may act
towards what. Kerby and Heimdal 7.8 cannot do this kind. Debian 12's packages and every library they load but the C
library's own, each pinned by sha256: 9,195,592 bytes to download. Linux x86-64 only, a test's alone, in no shipped
artifact. The dated archive keeps each file for good; Debian's own mirror drops one when the next is out."""

ARCHIVE = "https://snapshot.debian.org/archive/debian/20261220T000000Z/pool/main/"

# Debian's package -> its sha256, and the licence of what is run of it, read in the package's own file or, where that
# speaks of a whole project (e2fsprogs, libtool), in the library's source
PACKAGES = {
    "c/cyrus-sasl2/libsasl2-2_2.1.28+dfsg-10_amd64.deb": "11ee190ad39f8d7af441d2c8347388b9449434c73acc67b4b372445ac4152efa",  # BSD-4-Clause (CMU)
    "e/e2fsprogs/libcom-err2_1.47.0-2+b2_amd64.deb": "a2bac7015e78fbc0c504df3e441f3a22292f1d2d77f9ccda760057f3690e22f2",  # MIT (libcom_err, libss)
    "e/e2fsprogs/libss2_1.47.0-2+b2_amd64.deb": "24115749c09b4e259acff1f799faccd1748ff322bd638b09d820729cb3b24579",  # MIT (libcom_err, libss)
    "g/gmp/libgmp10_6.2.1+dfsg1-1.1_amd64.deb": "187aedef2ed763f425c1e523753b9719677633c7eede660401739e9c893482bd",  # LGPL-3.0-or-later or GPL-2.0-or-later
    "g/gnutls28/libgnutls30_3.7.9-2+deb12u7_amd64.deb": "30abec8c824feb1d2d7e9000a34083cccd19d139625e1b21547e3ac53b922f8e",  # LGPL-2.1-or-later
    "k/keyutils/libkeyutils1_1.6.3-2_amd64.deb": "cfac89e6a7a54ff3c6a4f843310e25efeddaa771baeae470bd98bd588c373563",  # LGPL-2.0-or-later
    "k/krb5/krb5-admin-server_1.20.1-2+deb12u5_amd64.deb": "6f7f8e908b04ce606a8d12df19c223d692ef50d62729ca196b131c3c68c613ff",  # MIT
    "k/krb5/krb5-kdc-ldap_1.20.1-2+deb12u5_amd64.deb": "31e7f4bf057dfda2ede4da0dfebc43f1b25ce09b188c060d831ab2a8f71db358",  # MIT
    "k/krb5/krb5-kdc_1.20.1-2+deb12u5_amd64.deb": "7d4da7d00a9f3f4d7b08e7361b70e7d65630ab71b1af83a090841e919f4b3656",  # MIT
    "k/krb5/libgssapi-krb5-2_1.20.1-2+deb12u5_amd64.deb": "d8b87aea91b956b416c01a28c44ff6228315ae3b73de40acddac3dc5043607d2",  # MIT
    "k/krb5/libgssrpc4_1.20.1-2+deb12u5_amd64.deb": "42227ed2c6fe45e4fbd125a32b2b2196a111489a0535f38c04d1b962ddb8f213",  # MIT
    "k/krb5/libk5crypto3_1.20.1-2+deb12u5_amd64.deb": "7b6e47d15c5c9cdcd456137533d8308aeba608a54cec73b28bd59bfc4b54cf06",  # MIT
    "k/krb5/libkadm5clnt-mit12_1.20.1-2+deb12u5_amd64.deb": "8a67a257172a9cc5755925cb6b53e6ac30a042c875eaf530f96b20446549a23d",  # MIT
    "k/krb5/libkadm5srv-mit12_1.20.1-2+deb12u5_amd64.deb": "07e9b7de4c7065ef362eb7ecbd67569915cac43074b9d6a48d3e8c30b5017638",  # MIT
    "k/krb5/libkdb5-10_1.20.1-2+deb12u5_amd64.deb": "225354f26df008a5e1559dbeb452d90c882b924b63885a658b54e86c634666eb",  # MIT
    "k/krb5/libkrb5-3_1.20.1-2+deb12u5_amd64.deb": "c90801be09701af221b54dd502a59cb378b7284ff31e480738baca317d2f7653",  # MIT
    "k/krb5/libkrb5support0_1.20.1-2+deb12u5_amd64.deb": "8b9c05f2d8d461a10d657b118f572af5bf8fd6c8f93dcef81e852c5ab0f428ab",  # MIT
    "libe/libev/libev4_4.33-1_amd64.deb": "1b35aebfabf4f1dba891c9cc0b7352e8402dac4efef1e34a41359ce5bd68aacf",  # BSD-2-Clause
    "libf/libffi/libffi8_3.4.4-1_amd64.deb": "6d9f6c25c30efccce6d4bceaa48ea86c329a3432abb360a141f76ac223a4c34a",  # MIT
    "libi/libidn2/libidn2-0_2.3.3-1+b1_amd64.deb": "d50716d5824083d667427817d506b45d3f59dc77e1ca52de000f3f62d4918afa",  # LGPL-3.0-or-later or GPL-2.0-or-later
    "libn/libnsl/libnsl2_1.3.0-2_amd64.deb": "c0d83437fdb016cb289436f49f28a36be44b3e8f1f2498c7e3a095f709c0d6f8",  # LGPL-2.1
    "libt/libtasn1-6/libtasn1-6_4.19.0-2+deb12u1_amd64.deb": "2c27c613b69be248d09432839ea3d3382f6ee27fabaa65987aa2d884cd00afda",  # LGPL-2.1-or-later
    "libt/libtirpc/libtirpc3_1.3.3+ds-1_amd64.deb": "2a46d5a5e9486da11ffeff5740931740d6deae4f92cd6098df060dc5dff1e1c7",  # BSD-3-Clause
    "libt/libtool/libltdl7_2.4.7-7~deb12u1_amd64.deb": "8070b550321d4bd1c298f52f75374898d39112b709026d2ea5362ef1277b775a",  # LGPL-2.0-or-later
    "libu/libunistring/libunistring2_1.0-2_amd64.deb": "d466bbfe011d764d793c1d9d777cad9c7cf65b938e11598f27408171ad95a951",  # LGPL-3.0-or-later or GPL-2.0-or-later
    "libv/libverto/libverto-libev1_0.3.1-1_amd64.deb": "e652707634e40859f92202af76bafd25cc948ab028ef2a45ba0f5efac145baf5",  # MIT
    "libv/libverto/libverto1_0.3.1-1_amd64.deb": "a4035f87518bc1e34c5b96585cb289548be07c7f8a2af05de4b634a9b345864c",  # MIT
    "libx/libxcrypt/libcrypt1_4.4.33-2_amd64.deb": "f5f60a5cdfd4e4eaa9438ade5078a57741a7a78d659fcb0c701204f523e8bd29",  # LGPL-2.1-or-later
    "n/nettle/libhogweed6_3.8.1-2_amd64.deb": "ed8185c28b2cb519744a5a462dcd720d3b332c9b88a1d0002eac06dc8550cb94",  # LGPL-3.0-or-later or GPL-2.0-or-later
    "n/nettle/libnettle8_3.8.1-2_amd64.deb": "45922e6e289ffd92f0f92d2bb9159e84236ff202d552a461bf10e5335b3f0261",  # LGPL-3.0-or-later or GPL-2.0-or-later
    "o/openldap/libldap-2.5-0_2.5.13+dfsg-5_amd64.deb": "4b6c30f6554149c594628d945edc6003f0eea8d0cc1341638c0e71375db147ed",  # OpenLDAP-2.8
    "o/openldap/slapd_2.5.13+dfsg-5_amd64.deb": "5f2dba895d6bc80bb8cd2f4fbb58927431bb2217efa99d07811dc685a60cbcfd",  # OpenLDAP-2.8
    "o/openssl/libssl3_3.0.20-1~deb12u2_amd64.deb": "89be24b41bff568ee6e7caf5680a3d808e80315ed92e407056ce0fa7a5bda025",  # Apache-2.0
    "p/p11-kit/libp11-kit0_0.24.1-2_amd64.deb": "251330faddbf013f060fcdb41f4b0c037c8a6e89ba7c09b04bfcc4e3f0807b22",  # BSD-3-Clause
    "t/tcp-wrappers/libwrap0_7.6.q-32_amd64.deb": "cbce2669a3ba4d74cfdc52b14f38014893e23d85a33d109a3422c342eefc55f8",  # TCP Wrappers' own: use and copying free
}

def _mit_kerberos_impl(rctx):
    for package, sha256 in PACKAGES.items():
        rctx.download_and_extract(
            url = [ARCHIVE + package, "https://deb.debian.org/debian/pool/main/" + package],
            sha256 = sha256,
            type = "deb",
            output = "package",
        )
        rctx.extract("package/data.tar.xz", output = "mit")
        rctx.delete("package")
    rctx.file("mit/MIT_ROOT", "MIT Kerberos on OpenLDAP\n")
    rctx.file("BUILD.bazel", """\
filegroup(
    name = "mit_kerberos",
    testonly = True,
    srcs = glob([
        "mit/etc/ldap/schema/*.schema",
        "mit/lib/x86_64-linux-gnu/**",
        "mit/usr/lib/ldap/back_mdb*",
        "mit/usr/lib/x86_64-linux-gnu/**",
        "mit/usr/sbin/*",
        "mit/usr/share/doc/krb5-kdc-ldap/*",
    ]),
    visibility = ["//visibility:public"],
)

exports_files(["mit/MIT_ROOT"])
""")

mit_kerberos_repository = repository_rule(implementation = _mit_kerberos_impl)

def _extension_impl(module_ctx):
    mit_kerberos_repository(name = "mit_kerberos")
    return module_ctx.extension_metadata(reproducible = True)

mit_kerberos = module_extension(implementation = _extension_impl)
