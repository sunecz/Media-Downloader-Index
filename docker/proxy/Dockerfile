FROM ubuntu/squid:6.6-24.04_beta

# Wraps the base image's /usr/local/bin/entrypoint.sh.
COPY entrypoint.sh /opt/proxy/entrypoint.sh
RUN chmod +x /opt/proxy/entrypoint.sh

ENTRYPOINT ["/opt/proxy/entrypoint.sh"]
# Base image's default CMD (reset by ENTRYPOINT). -N: no daemonizing, or
# entrypoint.sh sees an exit.
CMD ["-f", "/etc/squid/squid.conf", "-NYC"]
