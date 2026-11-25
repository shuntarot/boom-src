# Generate outputs/<version>-<width>/BoomTop.sv

# Any sbt 1.x launcher; it runs the sbt of project/build.properties.
SBT_OPTS  ?= -Xmx16G -Xss8M
export SBT_OPTS
SBT       ?= sbt -batch
OUTPUTS   := outputs
SOURCES   := build.sbt $(wildcard src/main/scala/*.scala) bootrom/bootrom.img

all: $(OUTPUTS)/v3-w2/BoomTop.sv $(OUTPUTS)/v3-w4/BoomTop.sv

# BOOM v3, decode width 2
$(OUTPUTS)/v3-w2/BoomTop.sv: $(SOURCES)
	$(SBT) "boomSrc/runMain boomsrc.V3W2Main --target-dir $(OUTPUTS)/v3-w2"

# BOOM v3, decode width 4
$(OUTPUTS)/v3-w4/BoomTop.sv: $(SOURCES)
	$(SBT) "boomSrc/runMain boomsrc.V3W4Main --target-dir $(OUTPUTS)/v3-w4"

clean:
	rm -rf $(OUTPUTS)

.PHONY: all clean
