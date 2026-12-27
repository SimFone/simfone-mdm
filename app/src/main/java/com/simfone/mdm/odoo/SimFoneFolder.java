/*
 * SimFone MDM
 * Licensed under the Apache License, Version 2.0.
 */

package com.simfone.mdm.odoo;

import java.io.File;
import java.io.IOException;

/** Files the MDM may put on or take off the phone: directly inside one folder, nowhere else. */
public final class SimFoneFolder {
    private SimFoneFolder() {
    }

    /** @return the file for {@code name}, or null when the name isn't allowed or leads outside {@code folder} */
    public static File file(File folder, String name) throws IOException {
        if (name == null || !Formats.FILE_NAME.matcher(name).matches()) return null;
        File file = new File(folder, name);
        // Also catches a symbolic link to somewhere else
        return file.getCanonicalFile().equals(new File(folder.getCanonicalFile(), name)) ? file : null;
    }
}
