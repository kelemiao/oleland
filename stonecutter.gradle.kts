// Stonecutter controller: selects which Minecraft version src/ is written for.
// Sources are always edited in this version; 26.2 and 26.3 are not implemented yet.
stonecutter active "1.21.11"

stonecutter parameters {
    // Usable in sources as:  /*$ mod_version*/ "0.1.0";   and   /*$ minecraft*/ "1.21.11";
    // A swap replaces everything from its marker up to and including the next semicolon, which is why
    // its text ends with one. Use it only where the literal ends the statement: a field initialiser.
    swaps["mod_version"] = "\"${properties["mod.version"]}\";"
    swaps["minecraft"] = "\"${current.version}\";"

    targets["fapi"] = properties["deps.fabric_api"]
}
