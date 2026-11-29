'''
Test parser whose module imports a Java class that does not exist, like the
scripts/parsers/PythonParserJabber.py that IPED versions before #3002 copied
into their cases (it imports iped.parsers.whatsapp.Util, now
iped.parsers.util.ChatUtil). PythonParserTest checks that loading it disables
only this script. Its name sorts before PythonParserExample.py, so the scan
reaches it first.
'''

from org.apache.tika.io import NoSuchJavaClassForPythonParserTest


class BrokenImportParser:

    def getSupportedTypes(self, context):
        return ["application/x-broken-import-test"]

    def parse(self, stream, handler, metadata, context):
        pass
