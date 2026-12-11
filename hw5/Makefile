NUSMV ?= NuSMV
MODEL := request_response.smv
FLAT_MODEL := out/$(MODEL:.smv=.flat.smv)

.PHONY: all compile run
.DELETE_ON_ERROR:

all: run

compile: $(FLAT_MODEL)

run: $(FLAT_MODEL)
	"$(NUSMV)" -s -coi "$<"

$(FLAT_MODEL): $(MODEL) | out
	"$(NUSMV)" -s -is -ils -ofm "$@" "$<"

out:
	mkdir "$@"
