## Purpose

Generate [BOOM](https://github.com/riscv-boom/riscv-boom) tops for FPGA,
with the same ports, memory map and devices as
[rocket-src](https://github.com/shuntarot/rocket-src)'s `LinuxRocket`, so
that a harness for one runs the other.

```
git submodule update --init      # not --recursive: rocket-chip's own
                                 # submodules are not used
make                             # all (needs a JDK and sbt; ~16 GB of heap)
make outputs/v3-w2/BoomTop.sv    # or one
```

Each top is `outputs/<version>-<width>/BoomTop.sv`, one file of plain
Verilog: no randomization, no source locators, no external modules.
`printf` and `assert` stay, under `` `ifndef SYNTHESIS ``.

| Output | Config | Core |
|---|---|---|
| `v3-w2/BoomTop.sv` | `BoomV3W2Config` | BOOM v3 (SonicBOOM), BOOM's `MediumBoom`: fetch 4, decode 2, ROB 64, TAGE-L |
| `v3-w4/BoomTop.sv` | `BoomV3W4Config` | BOOM v3 (SonicBOOM), BOOM's `MegaBoom`: fetch 8, decode 4, ROB 128, TAGE-L |

The width in a name is the decode width. Each config is BOOM's own, as
BOOM sets it (`WithNMediumBooms`, `WithNMegaBooms`): a wider one has larger
caches too.

## BoomTop

| | |
|---|---|
| Core | one BOOM, RV64GC (`rv64imafdc`), Sv39, FPU |
| L1 | `v3-w2`: I 16 KB, D 16 KB, 4 ways, 64-byte lines; the data cache is non-blocking (2 MSHRs). `v3-w4`: I 32 KB, D 32 KB, 8 ways, 8 MSHRs, next-line prefetching |
| L2 | none; a broadcast hub keeps the L1 coherent |
| Memory | 2 GB at 0x8000_0000 on one 64-bit AXI4 port (`mem_axi4_0`) |
| Uncached window | 32 MB at 0x8200_0000, inside memory: the core does not cache it, so a host sees what the core writes there |
| Devices | CLINT at 0x200_0000, boot ROM at 0x1_0000, debug module on APB |
| Interrupts | timer and software (CLINT) only; no PLIC |
| Timer | mtime counts at 1/10 of the core clock |
| Clock | one: every bus and the core run on `clock` |

The ports are those of `LinuxRocket`, name for name:

- `boot_mode` picks the reset vector: 0 jumps to 0x8000_0000 (with the
  device tree's address in `a1`), 1 waits in the boot ROM for a debugger.
- The debug module is on APB (`debug_apb_*`, its own clock and reset): DMI
  register n is at byte address n * 4. rocket-chip's own APB export does not
  elaborate with Chisel 6, so `BoomTop` exports DMI and puts a small APB
  slave (`APBToDMI`) in front of it. Unlike `LinuxRocket`'s, it has no
  registers at 0xF00 and no error response: addresses wrap at the DMI's
  7 bits.

The device tree in the boot ROM is rocket-chip's and says nothing of the
uncached window; give Linux its own.

## Versions

The submodules are at the commits that Chipyard 1.15.0 (2026-11-10) pins,
except BOOM, which is newer:

| Submodule | Commit |
|---|---|
| `boom` | riscv-boom master `53cf7ac2` (2026-11-24). Chipyard pins `ba03175e` (2026-10-08); the commits since are fixes (MSHR allocation, DTLB refill G bit, elaboration with breakpoints) |
| `rocket-chip` | `ece7b9ad` |
| `cde`, `diplomacy`, `hardfloat`, `pmu` | `2bcaeae2`, `fe5e131d`, `0ecaef09`, `079b96f7` |

`build.sbt` builds them all from source: Scala 2.13.16, Chisel 6.7.0 (it
fetches its own `firtool`), sbt 1.8.2.

The BOOM repository holds both v3 and v4 (`src/main/scala/v3`, `v4`). This
one starts with v3; v4 is another config on the same sources.

Licensed under Apache-2.0.
