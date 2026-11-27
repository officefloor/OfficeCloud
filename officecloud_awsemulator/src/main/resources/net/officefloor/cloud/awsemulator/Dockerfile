# AWS Emulator image, built from the official Linux package.
# The CPU is read with uname, as the classic Docker builder does not set TARGETARCH.
FROM public.ecr.aws/amazonlinux/amazonlinux:2023-minimal
RUN a="$(uname -m)" \
    && case "$a" in x86_64|aarch64) ;; *) echo "Unsupported CPU $a" && exit 1 ;; esac \
    && curl -fsSLo /tmp/aws-emulator.rpm \
       "https://downloads.aws.com/aws-emulator/packages/aws-emulator/LTS/latest/aws-emulator-$a.rpm" \
    && rpm -i /tmp/aws-emulator.rpm && rm /tmp/aws-emulator.rpm \
    && mkdir -p /home/emulator && chown 1000 /home/emulator
USER 1000
ENV HOME=/home/emulator
ENV PATH=/opt/aws-emulator/bin:$PATH
ENV EMULATOR_TELEMETRY=off
EXPOSE 9297
ENTRYPOINT ["aws-emulator", "-b", "0.0.0.0", "-t", "off"]
