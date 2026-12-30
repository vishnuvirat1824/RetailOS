#!/bin/sh
set -eu

mysql_ca=/etc/secrets/mysql-ca.pem
if [ -f "$mysql_ca" ]; then
    umask 077
    trust_dir=$(mktemp -d)
    keytool -importcert -noprompt -alias retailos-mysql-ca -file "$mysql_ca" \
        -keystore "$trust_dir/mysql.p12" -storetype PKCS12 -storepass changeit
    case "$DB_URL" in
        *\?*) separator='&' ;;
        *) separator='?' ;;
    esac
    export DB_URL="${DB_URL}${separator}trustCertificateKeyStoreUrl=file:${trust_dir}/mysql.p12&trustCertificateKeyStoreType=PKCS12&trustCertificateKeyStorePassword=changeit"
fi

exec java -XX:+UseSerialGC -XX:MaxRAMPercentage=55.0 -jar retailos.jar "$@"
