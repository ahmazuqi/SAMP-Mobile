//
// ARM32 / Thumb-2 instruction encoding helpers
// Mirror of asm64.h (ARMv8 namespace) but for ARMv7 Thumb-2 and ARM32.
// Written to match the style of the ARMv8 helpers by RusJJ used in this project.
//

#pragma once

#include <stdint.h>

namespace ARMv7 {

    // -------------------------------------------------------------------------
    // Thumb-2  B / BL  (32-bit encoding, T4 / BL T1)
    //   Encoding:  11110 | S | imm10 | 11 | J1 | 1 | J2 | imm11
    //   offset = SignExtend(S:I1:I2:imm10:imm11:0, 25)
    //   I1 = NOT(J1 XOR S),  I2 = NOT(J2 XOR S)
    // -------------------------------------------------------------------------
    union ThumbBBits
    {
        // Create a Thumb-2 B.W (isBL=false) or BL (isBL=true).
        // 'from' must be the address of the first halfword (bit0 = 0).
        // Returns two consecutive uint16 words packed into one uint32
        //   [15:0]  = first halfword,  [31:16] = second halfword.
        inline static uint32_t Create(uintptr_t from, uintptr_t to, bool isBL = false)
        {
            int32_t offset = (int32_t)(to - (from + 4));
            uint32_t S    = (offset >> 24) & 1;
            uint32_t I1   = (offset >> 23) & 1;
            uint32_t I2   = (offset >> 22) & 1;
            uint32_t imm10= (offset >> 12) & 0x3FF;
            uint32_t imm11= (offset >>  1) & 0x7FF;
            uint32_t J1   = (~(I1 ^ S)) & 1;
            uint32_t J2   = (~(I2 ^ S)) & 1;

            uint16_t hw1 = (uint16_t)(0xF000 | (S << 10) | imm10);
            uint16_t hw2;
            if (isBL)
                hw2 = (uint16_t)(0xD000 | (J1 << 13) | (J2 << 11) | imm11);
            else
                hw2 = (uint16_t)(0x9000 | (J1 << 13) | (J2 << 11) | imm11);

            return ((uint32_t)hw2 << 16) | hw1;
        }

        // Decode the branch target from the two halfwords.
        inline uintptr_t GetAddrTo(uintptr_t from)
        {
            uint16_t hw1 = (uint16_t)(addr & 0xFFFF);
            uint16_t hw2 = (uint16_t)(addr >> 16);
            uint32_t S    = (hw1 >> 10) & 1;
            uint32_t imm10= hw1 & 0x3FF;
            uint32_t J1   = (hw2 >> 13) & 1;
            uint32_t J2   = (hw2 >> 11) & 1;
            uint32_t imm11= hw2 & 0x7FF;
            uint32_t I1   = (~(J1 ^ S)) & 1;
            uint32_t I2   = (~(J2 ^ S)) & 1;
            int32_t  offset = (int32_t)((S << 24) | (I1 << 23) | (I2 << 22) |
                                        (imm10 << 12) | (imm11 << 1));
            if (S) offset |= (int32_t)0xFE000000; // sign-extend
            return from + 4 + (uint32_t)offset;
        }

        uint32_t addr;
    };

    // -------------------------------------------------------------------------
    // ARM32  B / BL  (unconditional, AL condition = 0xE)
    //   Encoding: cond(4) | 101 | L | imm24
    //   offset = SignExtend(imm24:00, 26)
    // -------------------------------------------------------------------------
    union ArmBBits
    {
        inline static uint32_t Create(uintptr_t from, uintptr_t to, bool isBL = false)
        {
            int32_t  offset = (int32_t)(to - (from + 8));
            uint32_t imm24  = (uint32_t)(offset >> 2) & 0x00FFFFFF;
            uint32_t L      = isBL ? 1u : 0u;
            return 0xEA000000 | (L << 24) | imm24;
        }

        inline uintptr_t GetAddrTo(uintptr_t from)
        {
            int32_t imm24 = (int32_t)(addr & 0x00FFFFFF);
            if (imm24 & 0x00800000) imm24 |= (int32_t)0xFF000000; // sign-extend
            return from + 8 + (uint32_t)(imm24 << 2);
        }

        struct
        {
            uint32_t imm24 : 24;
            uint32_t L     :  1;
            uint32_t pad   :  3; // 0b101
            uint32_t cond  :  4; // 0xE = AL
        };
        uint32_t addr;
    };

    // -------------------------------------------------------------------------
    // Thumb-2  MOV (immediate, T3 encoding)
    //   MOVW Rd, #imm16   0xF240_0000
    //   Only the low 16 bits of the immediate are encoded.
    // -------------------------------------------------------------------------
    union ThumbMOVWBits
    {
        inline static uint32_t Create(uint32_t imm16, uint32_t reg)
        {
            uint32_t i    = (imm16 >> 11) & 1;
            uint32_t imm4 = (imm16 >> 12) & 0xF;
            uint32_t imm3 = (imm16 >>  8) & 0x7;
            uint32_t imm8 =  imm16        & 0xFF;
            uint16_t hw1  = (uint16_t)(0xF240 | (i << 10) | imm4);
            uint16_t hw2  = (uint16_t)((imm3 << 12) | (reg << 8) | imm8);
            return ((uint32_t)hw2 << 16) | hw1;
        }

        uint32_t addr;
    };

    // -------------------------------------------------------------------------
    // Thumb-2  MOVT Rd, #imm16  (T1 encoding)  — upper 16 bits
    // -------------------------------------------------------------------------
    union ThumbMOVTBits
    {
        inline static uint32_t Create(uint32_t imm16, uint32_t reg)
        {
            uint32_t i    = (imm16 >> 11) & 1;
            uint32_t imm4 = (imm16 >> 12) & 0xF;
            uint32_t imm3 = (imm16 >>  8) & 0x7;
            uint32_t imm8 =  imm16        & 0xFF;
            uint16_t hw1  = (uint16_t)(0xF2C0 | (i << 10) | imm4);
            uint16_t hw2  = (uint16_t)((imm3 << 12) | (reg << 8) | imm8);
            return ((uint32_t)hw2 << 16) | hw1;
        }

        uint32_t addr;
    };

    // -------------------------------------------------------------------------
    // ARM32  MOV (immediate)  — only imm8 rotated, use MOVW/MOVT for full 32-bit
    //   MOV{S} Rd, #rot_imm   cond=AL, S=0
    // -------------------------------------------------------------------------
    union ArmMOVBits
    {
        inline static uint32_t Create(uint8_t imm8, uint8_t rot, uint32_t reg)
        {
            // imm = ROR(imm8, rot*2).  rot must be in [0,15].
            return 0xE3A00000 | ((rot & 0xF) << 8) | (imm8 & 0xFF) | ((reg & 0xF) << 12);
        }

        struct
        {
            uint32_t imm8 : 8;
            uint32_t rot  : 4;
            uint32_t Rd   : 4;
            uint32_t pad  : 16; // 0xE3A
        };
        uint32_t addr;
    };

    // -------------------------------------------------------------------------
    // ARM32  CMP (immediate, AL)   SUBS with Rd=0b1111 discards result
    //   CMP Rn, #imm8_rot
    // -------------------------------------------------------------------------
    union ArmCMPBits
    {
        inline static uint32_t Create(uint8_t imm8, uint8_t rot, uint32_t regn)
        {
            return 0xE3500000 | ((rot & 0xF) << 8) | (imm8 & 0xFF) | ((regn & 0xF) << 16);
        }

        struct
        {
            uint32_t imm8 : 8;
            uint32_t rot  : 4;
            uint32_t Rd   : 4; // 0b1111
            uint32_t Rn   : 4;
            uint32_t pad  : 12;
        };
        uint32_t addr;
    };

    // -------------------------------------------------------------------------
    // ARM32  NOP  (MOV R0, R0  with AL condition)
    // -------------------------------------------------------------------------
    static constexpr uint32_t ARM_NOP  = 0xE1A00000;

    // Thumb-2  NOP  (16-bit)
    static constexpr uint16_t THUMB_NOP = 0xBF00;

    // -------------------------------------------------------------------------
    // ARM32  BX LR  (return)
    // -------------------------------------------------------------------------
    static constexpr uint32_t ARM_BX_LR = 0xE12FFF1E;

    // Thumb  BX LR  (16-bit, 0x4770)
    static constexpr uint16_t THUMB_BX_LR = 0x4770;

    // -------------------------------------------------------------------------
    // Thumb-2  LDR PC, [PC, #0]  +  32-bit address literal
    //   Used by CHook::Redirect for Thumb targets.
    //   hw1 = 0xF8DF,  hw2 = 0xF000  → LDR PC, [PC, #0]
    // -------------------------------------------------------------------------
    static constexpr uint32_t THUMB_LDR_PC_PC0 =
        (uint32_t)(0xF000) << 16 | 0xF8DF;

} // namespace ARMv7
