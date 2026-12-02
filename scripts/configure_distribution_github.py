"""Configura o fork via gh. Não imprime conteúdo dos secrets nem cria chaves novas."""
import argparse
import base64
import json
import hashlib
import shutil
import os
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[1]
REPO = 'nkborba/Residencia_IA_CPS_FluIA'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apply', action='store_true')
    args = parser.parse_args()
    if not args.apply:
        parser.error('Revise e use --apply para cadastrar secrets/variáveis no fork.')
    env = {**os.environ, 'GH_HOST': 'github.com'}
    subprocess.run(['gh', 'api', '--hostname', 'github.com', 'user', '--silent'], env=env, check=True)
    config = (ROOT / 'android/app/google-services.json').read_text()
    document = json.loads(config)
    assert document['project_info']['project_id'] == 'fluia-aaac3'
    client = next(c for c in document['client']
                  if c['client_info']['android_client_info']['package_name'] == 'com.fluia.fluiagent')
    key = Path.home() / '.android/debug.keystore'
    # Usar a assinatura já conferida do APK instalado; não gerar outra a cada runner.
    assert key.is_file(), 'Keystore de homologação ausente'
    keytool = shutil.which('keytool') or '/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool'
    certificate = subprocess.check_output([keytool, '-exportcert', '-keystore', str(key),
        '-storepass', 'android', '-alias', 'androiddebugkey'])
    expected = 'e198ad9326f6b022a37f24d177a7cd54fbd30f4cb923bae1f6ef1044dba2519a'
    assert hashlib.sha256(certificate).hexdigest() == expected, 'Chave diferente da homologação; não enviada' 
    secrets = {'FLUIA_GOOGLE_SERVICES_JSON': config,
               'FLUIA_DEBUG_KEYSTORE_BASE64': base64.b64encode(key.read_bytes()).decode()}
    variables = {
        'FLUIA_FIREBASE_APP_ID': client['client_info']['mobilesdk_app_id'],
        'FLUIA_CHAT_URL': 'https://residenciaiacpsfluia-production.up.railway.app/chat',
        'FLUIA_WIF_PROVIDER': 'projects/955809889612/locations/global/workloadIdentityPools/fluia-github/providers/android-distribution',
        'FLUIA_FIREBASE_SERVICE_ACCOUNT': 'fluia-distribution@fluia-aaac3.iam.gserviceaccount.com',
        'FLUIA_SIGNING_SHA256': 'e198ad9326f6b022a37f24d177a7cd54fbd30f4cb923bae1f6ef1044dba2519a',
        'FLUIA_AUTO_DISTRIBUTE': 'false',  # Ativar após homologar a primeira entrega.
        'FLUIA_ANDROID_CI_ENABLED': 'true',
    }
    for kind, values in [('secret', secrets), ('variable', variables)]:
        for name, value in values.items():
            # stdin evita credenciais em argumentos/logs; erro do gh não contém o valor.
            subprocess.run(['gh', kind, 'set', name, '--repo', REPO],
                           input=value, text=True, env=env, check=True)
            print(f'{kind} configurado: {name}')
    print('CI habilitada. Distribuição automática permanece desligada até validar o envio manual.')


if __name__ == '__main__':
    main()
